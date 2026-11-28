package app.photopi.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import javax.imageio.ImageIO
import kotlin.random.Random

/**
 * Talks to a real PhotoPi server. Runs only when these are set:
 *   PHOTOPI_TEST_HOST, PHOTOPI_TEST_PORT        upload API address
 *   PHOTOPI_TEST_P12 + PHOTOPI_TEST_P12_PASSWORD  an allowed device (./photopi add-device)
 *   PHOTOPI_TEST_ROGUE_P12                      "path:password" of a device from a different CA
 *   PHOTOPI_TEST_ENROLL                         optional "token:galleryPort" from enroll-stage
 */
class ServerIntegrationTest {
    private val env = System.getenv()
    private val host = env["PHOTOPI_TEST_HOST"]
    private val port = env["PHOTOPI_TEST_PORT"]?.toIntOrNull() ?: 8443

    private fun identity(path: String, password: String) = Certs.parsePkcs12(File(path).readBytes(), password.toCharArray())

    private fun api(id: ParsedIdentity, pin: java.security.cert.X509Certificate = id.ca): PhotoPiApi {
        val client = Tls.client(PinnedTrustManager(pin), DeviceKeyManager(arrayOf(id.certificate)) { id.privateKey })
        return PhotoPiApi(client, PhotoPiApi.baseUrl(host!!, port)!!)
    }

    private fun jpeg(): ByteArray {
        val image = BufferedImage(64, 48, BufferedImage.TYPE_INT_RGB)
        for (x in 0 until 64) for (y in 0 until 48) image.setRGB(x, y, Random.nextInt())
        return ByteArrayOutputStream().also { ImageIO.write(image, "jpg", it) }.toByteArray()
    }

    @Test fun uploadsOverMutualTls() {
        Assume.assumeTrue("no test server configured", host != null)
        val me = identity(env["PHOTOPI_TEST_P12"]!!, env["PHOTOPI_TEST_P12_PASSWORD"]!!)
        val api = api(me)

        val ping = api.ping()
        assertTrue(ping.ok)
        assertEquals(Certs.commonName(me.certificate)!!.removePrefix("PhotoPi device "), ping.device)
        assertTrue("cert expiry reported", ping.certExpires != null)

        val bytes = jpeg()
        val sha = Certs.sha256Hex(bytes)
        assertFalse(api.exists(sha))
        var progress = 0L
        val result = api.upload(sha, bytes.size.toLong(), Instant.parse("2026-11-01T10:00:00Z"), "PXL_20261101_100000.jpg",
            { bytes.inputStream() }) { progress = it }
        assertEquals(UploadResult.STORED, result)
        assertEquals(bytes.size.toLong(), progress)
        assertTrue(api.exists(sha))
        assertEquals(UploadResult.ALREADY_THERE, api.upload(sha, bytes.size.toLong(), null, "again.jpg", { bytes.inputStream() }))

        // verify only reports files that passed the Pi's safety checks (asynchronous).
        val other = "0".repeat(64)
        var verified = emptySet<String>()
        repeat(20) {
            if (verified.isEmpty()) {
                verified = api.verify(listOf(sha, other))
                if (verified.isEmpty()) Thread.sleep(250)
            }
        }
        assertEquals(setOf(sha), verified)

        // The Pi checks the bytes against the hash.
        val wrong = jpeg()
        try {
            val real = Certs.sha256Hex(wrong)
            val claimed = (if (real[0] == 'f') "0" else "f") + real.substring(1)
            api.upload(claimed, wrong.size.toLong(), null, "x.jpg", { wrong.inputStream() })
            throw AssertionError("mismatched upload accepted")
        } catch (e: ApiException.Http) {
            assertEquals(422, e.code)
        }
        // Not a photo or video.
        val script = "<script>alert(1)</script>".toByteArray()
        try {
            api.upload(Certs.sha256Hex(script), script.size.toLong(), null, "x.jpg", { script.inputStream() })
            throw AssertionError("non-media upload accepted")
        } catch (e: ApiException.Http) {
            assertEquals(415, e.code)
        }

        // The library lists it once the safety check has run.
        var listed = false
        repeat(20) {
            if (!listed) {
                listed = api.media(null, 500).items.any { it.id == sha }
                if (!listed) Thread.sleep(250)
            }
        }
        assertTrue("uploaded photo listed", listed)
    }

    @Test fun refusesImpostorsBothWays() {
        Assume.assumeTrue("no test server configured", host != null && env["PHOTOPI_TEST_ROGUE_P12"] != null)
        val me = identity(env["PHOTOPI_TEST_P12"]!!, env["PHOTOPI_TEST_P12_PASSWORD"]!!)
        val (roguePath, roguePassword) = env["PHOTOPI_TEST_ROGUE_P12"]!!.split(":", limit = 2)
        val rogue = identity(roguePath, roguePassword)

        // Our app pinned to a different CA: the real Pi looks like an impostor.
        try {
            api(me, pin = rogue.ca).ping()
            throw AssertionError("server accepted with the wrong pin")
        } catch (e: ApiException.Untrusted) {
        }
        // A device certificate from another CA: the Pi refuses it.
        try {
            api(rogue, pin = me.ca).ping()
            throw AssertionError("rogue device accepted")
        } catch (e: ApiException.DeviceRejected) {
        } catch (e: ApiException) {
            throw AssertionError("expected DeviceRejected, got " +
                generateSequence(e as Throwable) { it.cause }.joinToString(" <- ") { "${it.javaClass.name}: ${it.message}" })
        }
    }

    @Test fun enrollsWithOneTimeCode() {
        val spec = env["PHOTOPI_TEST_ENROLL"]
        Assume.assumeTrue("no setup code staged", host != null && spec != null)
        val (token, galleryPort) = spec!!.split(":")
        val me = identity(env["PHOTOPI_TEST_P12"]!!, env["PHOTOPI_TEST_P12_PASSWORD"]!!)
        val fp = Certs.sha256Hex(me.ca.encoded)

        // A code with the wrong fingerprint never reaches the Pi's API.
        try {
            Enrollment.claim(SetupLink(host!!, port, galleryPort.toInt(), token, "1".repeat(64), null))
            throw AssertionError("enrolled with the wrong fingerprint")
        } catch (e: ApiException.Untrusted) {
        }
        val link = SetupLink(host!!, port, galleryPort.toInt(), token, fp, null)
        val reply = Enrollment.claim(link)
        val enrolled = Enrollment.identity(link, reply)
        assertTrue(api(enrolled).ping().ok)
        // One-time: the same code doesn't work twice.
        try {
            Enrollment.claim(link)
            throw AssertionError("code reused")
        } catch (e: ApiException.Http) {
            assertEquals(404, e.code)
        }
    }
}
