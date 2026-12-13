package top.nyqking.tronclasslite.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.URL

class UpdatePolicyTest {
    private val source = URL("https://example.test/lite/latest.json")
    private val hash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    private val standard = """{"versionCode":202,"versionName":"2.0.2","downloadUrl":"new.apk","sha256":"$hash"}"""

    private fun parse(raw: String) = UpdatePolicy.parse(raw, source, 201, "2.0.1")
    private fun available(raw: String) = (parse(raw) as UpdateCheckResult.Available).info
    private fun reject(block: () -> Unit) = assertThrows(ApiException::class.java) { block() }

    @Test fun standardRelativeUrlAndUppercaseHash() {
        val info = available(standard.replace(hash, hash.uppercase()))
        assertEquals("https://example.test/lite/new.apk", info.downloadUrl)
        assertEquals(hash, info.sha256)
        assertEquals(202, info.versionCode)
    }

    @Test fun versionCodeIsAuthoritative() {
        assertTrue(parse(standard.replace(":202", ":201")) is UpdateCheckResult.UpToDate)
        assertTrue(parse("""{"versionName":"2.0.1"}""") is UpdateCheckResult.UpToDate)
        reject { parse(standard.replace(":202", ":1.5")) }
        reject { parse("""{"versionName":"bad"}""") }
        reject { parse("not json") }
    }

    @Test fun githubApiUrlIsNotAnApkAndDigestBelongsToChosenAsset() {
        val payload = """
            {"tag_name":"v2.0.10","url":"https://api.example.test/releases/42",
             "assets":[
                {"name":"latest.json","browser_download_url":"https://example.test/latest.json"},
                {"name":"other.apk","browser_download_url":"https://example.test/other.apk"},
                {"name":"TronClass-Lite-2.0.10.apk","browser_download_url":"https://example.test/new.apk",
                 "digest":"sha256:$hash"}]}
        """
        val info = available(payload)
        assertEquals("https://example.test/new.apk", info.downloadUrl)
        assertEquals(hash, info.sha256)
        assertEquals("2.0.10", info.versionName)
        reject { parse(payload.replace("sha256:", "sha1:")) }
        reject { parse(payload.replace("TronClass-Lite-2.0.10.apk", "ambiguous.apk")) }
    }

    @Test fun missingAssetOrDigestDoesNotBecomeAnAvailableUpdate() {
        reject { parse("""{"tag_name":"v3.0.0","assets":[],"html_url":"https://example.test/"}""") }
        reject { parse("""{"versionCode":202,"sha256":"$hash"}""") }
        reject { parse("""{"versionCode":202,"downloadUrl":"package.apk"}""") }
        reject { parse(standard.replace(hash, "abc")) }
    }

    @Test fun httpsCheckedOnEveryHop() {
        reject { parse(standard.replace("new.apk", "http://example.test/new.apk")) }
        reject { UpdatePolicy.https("file:///tmp/a", source) }
        reject { UpdatePolicy.https("https://name@example.test/a", source) }
        reject { UpdatePolicy.https("http://another.example.test/redirect", source) }
        assertEquals("https://example.test/target", UpdatePolicy.https("../target", source).toString())
    }

    @Test fun normalizeSourcePreservesExplicitSchemesAndHostPorts() {
        val valid = Store.normalizeUrlKeepPath("HTTPS://example.test:8443/a")
        assertEquals("example.test", UpdatePolicy.https(valid).host)
        assertEquals("https://example.test:8443/a", Store.normalizeUrlKeepPath("example.test:8443/a"))
        assertEquals(Store.DEFAULT_UPDATE_URL, Store.normalizeUrlKeepPath(" "))
        for (input in listOf("HTTP://example.test", "ftp://example.test", "file:///tmp/a")) {
            reject { UpdatePolicy.https(Store.normalizeUrlKeepPath(input)) }
        }
    }

    @Test fun invalidSourceFailsWithoutOpeningANetworkConnection() = runBlocking {
        for (input in listOf("http://example.test/", "https://", "https://bad host/")) {
            assertTrue(AppUpdater.check(input, 201, "2.0.1") is UpdateCheckResult.Failed)
        }
    }

    private fun copy(data: String, length: Long, expected: String? = hash): String {
        val out = ByteArrayOutputStream()
        UpdatePolicy.readBounded(data.byteInputStream(), out, length, 3L, expected)
        return out.toString("UTF-8")
    }

    @Test fun streamingChecksDigestEvenWithoutLengthHeader() {
        assertEquals("abc", copy("abc", -1))
        assertEquals("abc", copy("abc", 3))
        reject { copy("abd", -1) }
        reject { copy("abc", -1, "") }
    }

    @Test fun emptyTruncatedAndOversizedBodiesAreRejected() {
        reject { copy("", 0, null) }
        reject { copy("ab", 3, null) }
        reject { copy("abc", 2, null) }
        reject { copy("abcd", -1, null) }
        reject { copy("abc", 4, null) }
    }

    @Test fun packageMustMatchCurrentSignerAndManifestAndMoveForward() {
        val info = available(standard)
        fun verify(
            pkg: String = "app", code: Long = 202, name: String = "2.0.2",
            signers: Set<String> = setOf("cert"), installed: Set<String> = setOf("cert"),
        ) = UpdatePolicy.checkIdentity(info, "app", 201, installed, pkg, code, name, signers)
        verify()
        reject { verify(pkg = "other") }
        reject { verify(code = 201) }
        reject { verify(code = 203) }
        reject { verify(name = "2.0.3") }
        reject { verify(signers = setOf("other")) }
        reject { verify(signers = emptySet(), installed = emptySet()) }
        reject { verify(signers = setOf("cert", "other")) }
    }
}
