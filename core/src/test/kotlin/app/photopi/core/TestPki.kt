package app.photopi.core

import org.junit.Assume
import java.io.File
import java.nio.file.Files

/** Builds a throwaway PhotoPi-style PKI with the openssl CLI (tests are skipped without it). */
class TestPki(name: String = "pki") {
    val dir: File = Files.createTempDirectory(name).toFile()

    private fun run(vararg args: String) {
        val process = ProcessBuilder(*args).directory(dir).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor() == 0) { "${args.joinToString(" ")} failed: $output" }
    }

    fun ca(prefix: String = "ca") {
        run("openssl", "ecparam", "-name", "secp384r1", "-genkey", "-noout", "-out", "$prefix.key")
        File(dir, "$prefix.ext").writeText(
            """
            [v3]
            basicConstraints=critical,CA:true,pathlen:0
            keyUsage=critical,keyCertSign,cRLSign
            subjectKeyIdentifier=hash
            """.trimIndent(),
        )
        run(
            "openssl", "req", "-x509", "-new", "-key", "$prefix.key", "-sha384", "-days", "30",
            "-subj", "/CN=PhotoPi Private CA/O=PhotoPi", "-extensions", "v3", "-config", "$prefix.ext", "-out", "$prefix.crt",
        )
    }

    /** A leaf certificate for `cn`, issued by the CA named `ca`. */
    fun leaf(cn: String, ca: String = "ca", usage: String = "clientAuth", san: String? = null) {
        run("openssl", "ecparam", "-name", "prime256v1", "-genkey", "-noout", "-out", "$cn.key")
        run("openssl", "req", "-new", "-key", "$cn.key", "-subj", "/CN=$cn/O=PhotoPi Device", "-out", "$cn.csr")
        File(dir, "$cn.ext").writeText(
            buildString {
                appendLine("basicConstraints=critical,CA:false")
                appendLine("keyUsage=critical,digitalSignature")
                appendLine("extendedKeyUsage=$usage")
                if (san != null) appendLine("subjectAltName=$san")
            },
        )
        run(
            "openssl", "x509", "-req", "-in", "$cn.csr", "-CA", "$ca.crt", "-CAkey", "$ca.key", "-CAcreateserial",
            "-sha256", "-days", "30", "-extfile", "$cn.ext", "-out", "$cn.crt",
        )
    }

    /** Packs `cn`'s key + certificate + the CA like `./photopi add-device` does. */
    fun p12(cn: String, password: String, ca: String = "ca", legacy: Boolean = true): ByteArray {
        val alg = if (legacy) {
            arrayOf("-keypbe", "PBE-SHA1-3DES", "-certpbe", "PBE-SHA1-3DES", "-macalg", "sha1")
        } else {
            arrayOf("-keypbe", "AES-256-CBC", "-certpbe", "AES-256-CBC", "-macalg", "sha256")
        }
        run(
            "openssl", "pkcs12", "-export", *alg, "-inkey", "$cn.key", "-in", "$cn.crt", "-certfile", "$ca.crt",
            "-name", cn, "-passout", "pass:$password", "-out", "$cn.p12",
        )
        return File(dir, "$cn.p12").readBytes()
    }

    fun file(name: String) = File(dir, name)

    companion object {
        fun assumeOpenssl() {
            val ok = try {
                ProcessBuilder("openssl", "version").start().waitFor() == 0
            } catch (e: Exception) {
                false
            }
            Assume.assumeTrue("openssl not installed", ok)
        }
    }
}
