package app.photopi.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.cert.CertificateException

class AddressesTest {
    @Test fun parsesAndRejects() {
        assertEquals(0xC0A80132L, Addresses.parseIPv4("192.168.1.50"))
        listOf("192.168.1", "1.2.3.4.5", "256.1.1.1", "01.2.3.4", "1.2.3.-4", "a.b.c.d", "", "1..2.3").forEach {
            assertNull(it, Addresses.parseIPv4(it))
        }
    }

    @Test fun ranges() {
        assertTrue(Addresses.isPrivateIPv4(Addresses.parseIPv4("10.0.0.1")!!))
        assertTrue(Addresses.isPrivateIPv4(Addresses.parseIPv4("172.31.255.1")!!))
        assertFalse(Addresses.isPrivateIPv4(Addresses.parseIPv4("172.32.0.1")!!))
        assertFalse(Addresses.isPrivateIPv4(Addresses.parseIPv4("8.8.8.8")!!))
        assertTrue(Addresses.isTailscale("100.101.102.103"))
        assertFalse(Addresses.isTailscale("100.128.0.1"))
        assertTrue(Addresses.sameSubnet(Addresses.parseIPv4("192.168.1.50")!!, Addresses.parseIPv4("192.168.1.7")!!, 24))
        assertFalse(Addresses.sameSubnet(Addresses.parseIPv4("192.168.1.50")!!, Addresses.parseIPv4("192.168.2.7")!!, 24))
    }

    @Test fun hosts() {
        listOf("photopi.local", "192.168.1.50", "pi").forEach { assertTrue(it, Addresses.isValidHost(it)) }
        listOf("https://pi", "pi:8443", "pi/x", "1.2.3", "a b", "-pi", "").forEach { assertFalse(it, Addresses.isValidHost(it)) }
    }
}

class SetupLinkTest {
    private val token = "A".repeat(40) + "b-_"
    private val fp = "ab".repeat(32)

    @Test fun parsesValidLink() {
        val link = SetupLink.parse("photopi://enroll?h=192.168.1.50&u=8443&g=8444&t=$token&f=${fp.uppercase()}&ts=100.64.1.2")
        assertNotNull(link)
        link!!
        assertEquals("192.168.1.50", link.host)
        assertEquals(8443, link.uploadPort)
        assertEquals(8444, link.galleryPort)
        assertEquals(fp, link.caFingerprint)
        assertEquals("100.64.1.2", link.tailscaleHost)
    }

    @Test fun rejectsUnsafeLinks() {
        val bad = listOf(
            "photopi://enroll?h=8.8.8.8&u=8443&g=8444&t=$token&f=$fp", // public address
            "photopi://enroll?h=photopi.local&u=8443&g=8444&t=$token&f=$fp", // must be an IP
            "photopi://enroll?h=192.168.1.5&u=0&g=8444&t=$token&f=$fp",
            "photopi://enroll?h=192.168.1.5&u=8443&g=8444&t=short&f=$fp",
            "photopi://enroll?h=192.168.1.5&u=8443&g=8444&t=$token&f=abc",
            "photopi://enroll?h=192.168.1.5&u=8443&g=8444&t=$token&f=$fp&ts=8.8.8.8", // not Tailscale
            "photopi://enroll?h=192.168.1.5&h=10.0.0.1&u=8443&g=8444&t=$token&f=$fp", // ambiguous
            "https://enroll?h=192.168.1.5&u=8443&g=8444&t=$token&f=$fp",
            "photopi://other?h=192.168.1.5&u=8443&g=8444&t=$token&f=$fp",
            "photopi://x@enroll?h=192.168.1.5&u=8443&g=8444&t=$token&f=$fp",
            "not a link",
        )
        bad.forEach { assertNull(it, SetupLink.parse(it)) }
    }
}

class LedgerTest {
    private fun tempFile(): File = File(Files.createTempDirectory("ledger").toFile(), "ledger.json")

    @Test fun remembersUploadsAndPersists() {
        val file = tempFile()
        val ledger = UploadLedger(file)
        ledger.markUploaded("external/1", "a".repeat(64), 100, 5)
        assertTrue(ledger.isUploaded("external/1", 100, 5))
        assertFalse("edited file needs uploading again", ledger.isUploaded("external/1", 101, 6))
        ledger.save()
        val reloaded = UploadLedger(file)
        assertTrue(reloaded.isUploaded("external/1", 100, 5))
        assertEquals(1, reloaded.forget(setOf("a".repeat(64))))
        assertFalse(reloaded.isUploaded("external/1", 100, 5))
    }

    @Test fun backsOff() {
        val ledger = UploadLedger(tempFile())
        val now = 1_000_000L
        ledger.recordFailure("k", UploadLedger.FailureKind.NETWORK, now)
        assertFalse(ledger.canAttempt("k", now + 1))
        assertTrue(ledger.canAttempt("k", now + 60_001))
        assertFalse(ledger.isPermanentlyFailed("k"))
        repeat(8) { ledger.recordFailure("k", UploadLedger.FailureKind.ITEM, now) }
        assertTrue(ledger.isPermanentlyFailed("k"))
        ledger.retryFailed()
        assertTrue(ledger.canAttempt("k", now))
    }

    @Test fun survivesDamagedFile() {
        val file = tempFile()
        file.writeText("{not json")
        assertFalse(UploadLedger(file).isUploaded("x", 1, 1))
    }
}

class ApiHelpersTest {
    @Test fun encodesFilenames() {
        assertEquals("IMG_0001.JPG", PhotoPiApi.encodeFilename("IMG_0001.JPG"))
        assertEquals("caf%C3%A9%20%2F..%2Fx.jpg", PhotoPiApi.encodeFilename("café /../x.jpg"))
        assertTrue(PhotoPiApi.encodeFilename("é".repeat(500)).length <= 400)
        assertFalse(PhotoPiApi.encodeFilename("é".repeat(500)).endsWith("%"))
    }

    @Test fun baseUrlIsAlwaysHttps() {
        assertEquals("https://192.168.1.50:8443/", PhotoPiApi.baseUrl("192.168.1.50", 8443).toString())
        assertNull(PhotoPiApi.baseUrl("http://evil", 8443))
        assertNull(PhotoPiApi.baseUrl("192.168.1.50", 70000))
    }
}

class CertsTest {
    @Test fun readsDeviceFilesLikeAddDeviceMakes() {
        TestPki.assumeOpenssl()
        val pki = TestPki()
        pki.ca()
        pki.leaf("josh-phone")
        for (legacy in listOf(true, false)) {
            val parsed = Certs.parsePkcs12(pki.p12("josh-phone", "pw-1234", legacy = legacy), "pw-1234".toCharArray())
            assertEquals("josh-phone", Certs.commonName(parsed.certificate))
            assertEquals(Certs.sha256Hex(pki.file("ca.crt").readText().let(::pemToDer)), Certs.sha256Hex(parsed.ca.encoded))
        }
    }

    @Test fun wrongPassword() {
        TestPki.assumeOpenssl()
        val pki = TestPki()
        pki.ca()
        pki.leaf("dev")
        try {
            Certs.parsePkcs12(pki.p12("dev", "right"), "wrong".toCharArray())
            fail()
        } catch (e: IdentityException) {
            assertEquals(IdentityException.Reason.WRONG_PASSWORD, e.reason)
        }
        try {
            Certs.parsePkcs12(ByteArray(100) { 7 }, "x".toCharArray())
            fail()
        } catch (e: IdentityException) {
            assertEquals(IdentityException.Reason.UNREADABLE, e.reason)
        }
    }

    @Test fun rejectsCertificateFromAnotherCA() {
        TestPki.assumeOpenssl()
        val pki = TestPki()
        pki.ca("ca")
        pki.ca("rogue")
        pki.leaf("dev", ca = "rogue")
        // Packed with the *real* CA: the certificate doesn't chain to it.
        try {
            Certs.parsePkcs12(pki.p12("dev", "pw", ca = "ca"), "pw".toCharArray())
            fail()
        } catch (e: IdentityException) {
            assertTrue(e.reason == IdentityException.Reason.CHAIN_INVALID || e.reason == IdentityException.Reason.NO_CA)
        }
    }

    @Test fun pinnedTrustOnlyAcceptsOurCA() {
        TestPki.assumeOpenssl()
        val pki = TestPki()
        pki.ca("ca")
        pki.ca("rogue")
        pki.leaf("server", ca = "ca", usage = "serverAuth", san = "IP:192.168.1.50")
        pki.leaf("impostor", ca = "rogue", usage = "serverAuth", san = "IP:192.168.1.50")
        pki.leaf("client-only", ca = "ca", usage = "clientAuth", san = "IP:192.168.1.50")
        val ca = Certs.parseCertificate(pemToDer(pki.file("ca.crt").readText()))
        val rogue = Certs.parseCertificate(pemToDer(pki.file("rogue.crt").readText()))
        fun cert(name: String) = Certs.parseCertificate(pemToDer(pki.file("$name.crt").readText()))
        val trust = PinnedTrustManager(ca)
        trust.checkServerTrusted(arrayOf(cert("server"), ca), "EC")
        trust.checkServerTrusted(arrayOf(cert("server")), "EC")
        for (chain in listOf(arrayOf(cert("impostor"), rogue), arrayOf(cert("impostor"), ca), arrayOf(cert("client-only"), ca), arrayOf(ca))) {
            try {
                trust.checkServerTrusted(chain, "EC")
                fail("accepted ${chain[0].subjectX500Principal}")
            } catch (expected: CertificateException) {
            }
        }
        val setup = FingerprintTrustManager(Certs.sha256Hex(ca.encoded))
        setup.checkServerTrusted(arrayOf(cert("server"), ca), "EC")
        try {
            setup.checkServerTrusted(arrayOf(cert("server")), "EC") // CA not presented: can't match the code
            fail()
        } catch (expected: CertificateException) {
        }
        try {
            FingerprintTrustManager(Certs.sha256Hex(ca.encoded)).checkServerTrusted(arrayOf(cert("impostor"), rogue), "EC")
            fail()
        } catch (expected: CertificateException) {
        }
    }
}

fun pemToDer(pem: String): ByteArray = java.util.Base64.getMimeDecoder().decode(
    pem.lineSequence().filterNot { it.startsWith("-----") }.joinToString(""),
)
