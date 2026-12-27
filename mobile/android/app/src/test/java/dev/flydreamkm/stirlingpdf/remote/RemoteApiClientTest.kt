package dev.flydreamkm.stirlingpdf.remote

import dev.flydreamkm.stirlingpdf.adapter.AndroidPdfAdapter
import dev.flydreamkm.stirlingpdf.engine.PdfInputSource
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Date
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RemoteApiClientTest {

    private lateinit var server: MockWebServer
    private lateinit var outputsDir: File
    private lateinit var client: RemoteApiClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val app = RuntimeEnvironment.getApplication()
        outputsDir = File(app.cacheDir, AndroidPdfAdapter.OUTPUTS_DIR_NAME)
        outputsDir.deleteRecursively()
        outputsDir.mkdirs()
        client = RemoteApiClient(outputsDir)
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
        outputsDir.deleteRecursively()
    }

    @Test
    fun checkStatusSendsPathAndOptionalApiKeyAndParsesVersion() {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"status":"UP","version":"1.2.3"}"""),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"status":"UP"}"""),
        )

        val baseUrl = server.url("/stirling").toString().trimEnd('/')
        val withKey = client.checkStatus(
            StoredServerConfig(
                baseUrl = baseUrl,
                allowCleartextLocalHttp = true,
                apiKey = "top-secret-key",
            ),
        )
        assertEquals("UP", withKey.status)
        assertEquals("1.2.3", withKey.version)

        val firstReq = server.takeRequest()
        assertEquals("GET", firstReq.method)
        assertEquals("/stirling/api/v1/info/status", firstReq.path)
        assertEquals("top-secret-key", firstReq.getHeader("X-API-KEY"))

        val noAuth = client.checkStatus(
            StoredServerConfig(
                baseUrl = baseUrl,
                allowCleartextLocalHttp = true,
                apiKey = null,
            ),
        )
        assertEquals("UP", noAuth.status)
        assertNull(noAuth.version)

        val secondReq = server.takeRequest()
        assertNull(secondReq.getHeader("X-API-KEY"))
    }

    @Test
    fun compressPdfSendsStreamingMultipartAndWritesVerifiedSha256FileAtomically() {
        val inputBytes = "%PDF-1.4\n%fake-input-content\n".toByteArray()
        val responsePdfBytes = "%PDF-1.7\n%compressed-binary-payload-0123456789\n%%EOF\n".toByteArray()

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/pdf")
                .setHeader(
                    "Content-Disposition",
                    """form-data; name="attachment"; filename="../dir/my%20report.pdf"""",
                )
                .setBody(Buffer().write(responsePdfBytes)),
        )

        val config = StoredServerConfig(
            baseUrl = server.url("/").toString().trimEnd('/'),
            allowCleartextLocalHttp = true,
            apiKey = "compress-key-xyz",
        )

        val output = client.compressPdf(
            config = config,
            request = RemoteCompressRequest(
                inputSource = PdfInputSource { ByteArrayInputStream(inputBytes) },
                fileName = "source.pdf",
                contentLength = inputBytes.size.toLong(),
                optimizeLevel = 7,
                grayscale = true,
                linearize = true,
            ),
        )

        val recorded = server.takeRequest()
        assertEquals("POST", recorded.method)
        assertEquals("/api/v1/misc/compress-pdf", recorded.path)
        assertEquals("compress-key-xyz", recorded.getHeader("X-API-KEY"))

        val parts = parseMultipartParts(recorded.getHeader("Content-Type")!!, recorded.body.readByteArray())
        assertEquals(listOf("7"), parts.textValues("optimizeLevel"))
        assertEquals(listOf("true"), parts.textValues("grayscale"))
        assertEquals(listOf("true"), parts.textValues("linearize"))
        val filePart = parts.first { it.name == "fileInput" }
        assertEquals(sha256Hex(inputBytes), sha256Hex(filePart.bytes))

        val outputFile = File(output.path)
        assertTrue(outputFile.exists())
        assertEquals("my report.pdf", output.name)
        assertEquals(ResponseFileResolver.MIME_PDF, output.mimeType)
        assertEquals(responsePdfBytes.size.toLong(), output.size)
        assertEquals(sha256Hex(responsePdfBytes), sha256Hex(outputFile.readBytes()))

        // Ensure temp download files were atomically renamed with no leftover .tmp files.
        val leftoverTmps = outputFile.parentFile!!.listFiles { f -> f.name.endsWith(".tmp") }
        assertEquals(0, leftoverTmps?.size ?: 0)
    }

    @Test
    fun ocrPdfEncodesRepeatedLanguagesAndSupportsPdfAndZipSidecarResponses() {
        val inputBytes = "%PDF-1.4\n%scan-input\n".toByteArray()
        val ocrPdfBytes = "%PDF-1.7\n%ocr-searchable-pdf\n%%EOF\n".toByteArray()
        val ocrZipBytes = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00, 0x00, 0x00) + "fake-zip-body".toByteArray()

        // 1) Standard OCR PDF response
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/pdf")
                .setHeader("Content-Disposition", """form-data; name="attachment"; filename="scan_ocr.pdf"""")
                .setBody(Buffer().write(ocrPdfBytes)),
        )
        // 2) Sidecar ZIP response using Stirling-PDF's real application/octet-stream + .zip filename
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/octet-stream")
                .setHeader("Content-Disposition", """form-data; name="attachment"; filename="scan%20sidecar.zip"""")
                .setBody(Buffer().write(ocrZipBytes)),
        )

        val config = StoredServerConfig(
            baseUrl = server.url("/").toString().trimEnd('/'),
            allowCleartextLocalHttp = true,
            apiKey = "ocr-api-key",
        )

        val pdfOutput = client.ocrPdf(
            config = config,
            request = RemoteOcrRequest(
                inputSource = PdfInputSource { ByteArrayInputStream(inputBytes) },
                fileName = "scan.pdf",
                contentLength = inputBytes.size.toLong(),
                languages = listOf("eng", "chi_sim"),
                ocrType = "skip-text",
                ocrRenderType = "hocr",
                sidecar = false,
            ),
        )

        val pdfReq = server.takeRequest()
        assertEquals("POST", pdfReq.method)
        assertEquals("/api/v1/misc/ocr-pdf", pdfReq.path)
        assertEquals("ocr-api-key", pdfReq.getHeader("X-API-KEY"))

        val pdfParts = parseMultipartParts(pdfReq.getHeader("Content-Type")!!, pdfReq.body.readByteArray())
        // Critical contract: repeated "languages" parts, matching objectToFormData & Spring @ModelAttribute
        assertEquals(listOf("eng", "chi_sim"), pdfParts.textValues("languages"))
        assertEquals(listOf("skip-text"), pdfParts.textValues("ocrType"))
        assertEquals(listOf("hocr"), pdfParts.textValues("ocrRenderType"))
        assertEquals(listOf("false"), pdfParts.textValues("sidecar"))
        assertEquals("application/pdf", pdfOutput.mimeType)
        assertEquals("scan_ocr.pdf", pdfOutput.name)
        assertEquals(sha256Hex(ocrPdfBytes), sha256Hex(File(pdfOutput.path).readBytes()))

        val zipOutput = client.ocrPdf(
            config = config,
            request = RemoteOcrRequest(
                inputSource = PdfInputSource { ByteArrayInputStream(inputBytes) },
                fileName = "scan.pdf",
                contentLength = inputBytes.size.toLong(),
                languages = listOf("eng", "chi_sim"),
                ocrType = "force-ocr",
                ocrRenderType = "sandwich",
                sidecar = true,
            ),
        )

        val zipReq = server.takeRequest()
        val zipParts = parseMultipartParts(zipReq.getHeader("Content-Type")!!, zipReq.body.readByteArray())
        assertEquals(listOf("eng", "chi_sim"), zipParts.textValues("languages"))
        assertEquals(listOf("force-ocr"), zipParts.textValues("ocrType"))
        assertEquals(listOf("sandwich"), zipParts.textValues("ocrRenderType"))
        assertEquals(listOf("true"), zipParts.textValues("sidecar"))

        assertEquals(ResponseFileResolver.MIME_ZIP, zipOutput.mimeType)
        assertEquals("scan sidecar.zip", zipOutput.name)
        assertEquals(sha256Hex(ocrZipBytes), sha256Hex(File(zipOutput.path).readBytes()))
    }

    @Test
    fun supportsTextPlainResponseWithExtensionFallback() {
        val textBytes = "OCR extracted plain text\n第二行文本".toByteArray(Charsets.UTF_8)
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/plain; charset=utf-8")
                .setBody(Buffer().write(textBytes)),
        )

        val config = StoredServerConfig(
            baseUrl = server.url("/").toString().trimEnd('/'),
            allowCleartextLocalHttp = true,
        )
        val output = client.ocrPdf(
            config = config,
            request = RemoteOcrRequest(
                inputSource = PdfInputSource { ByteArrayInputStream("%PDF-1.4\n".toByteArray()) },
                fileName = "notes.pdf",
                languages = listOf("eng"),
                sidecar = false,
            ),
        )

        assertEquals(ResponseFileResolver.MIME_TXT, output.mimeType)
        assertTrue(output.name.endsWith(".txt"))
        assertEquals(sha256Hex(textBytes), sha256Hex(File(output.path).readBytes()))
    }

    @Test
    fun mapsHttp401413503AndOtherErrorsToStructuredChineseErrorsWithoutLeakingApiKey() {
        val secretKey = "super-sensitive-api-key-12345"
        val cases = listOf(
            400 to RemoteErrorCode.REMOTE_BAD_REQUEST,
            401 to RemoteErrorCode.REMOTE_UNAUTHORIZED,
            403 to RemoteErrorCode.REMOTE_FORBIDDEN,
            413 to RemoteErrorCode.REMOTE_PAYLOAD_TOO_LARGE,
            500 to RemoteErrorCode.REMOTE_SERVER_ERROR,
            503 to RemoteErrorCode.REMOTE_SERVICE_UNAVAILABLE,
        )

        val config = StoredServerConfig(
            baseUrl = server.url("/").toString().trimEnd('/'),
            allowCleartextLocalHttp = true,
            apiKey = secretKey,
        )

        for ((httpStatus, expectedCode) in cases) {
            server.enqueue(
                MockResponse()
                    .setResponseCode(httpStatus)
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"message":"error referencing $secretKey"}"""),
            )

            try {
                client.compressPdf(
                    config = config,
                    request = RemoteCompressRequest(
                        inputSource = PdfInputSource { ByteArrayInputStream("%PDF-1.4\n".toByteArray()) },
                        fileName = "doc.pdf",
                        optimizeLevel = 5,
                    ),
                )
                fail("Expected RemoteApiException for HTTP $httpStatus")
            } catch (ex: RemoteApiException) {
                assertEquals(expectedCode, ex.code)
                assertEquals(httpStatus, ex.httpStatus)
                assertFalse("API key leaked in message for $httpStatus", ex.message.contains(secretKey))
                assertFalse("API key leaked in details for $httpStatus", ex.details.toString().contains(secretKey))
            }
        }
    }

    @Test
    fun mapsReadTimeoutToRemoteTimeout() {
        val fastTimeoutClient = RemoteApiClient(
            outputsRootDir = outputsDir,
            baseClient = OkHttpClient.Builder()
                .connectTimeout(1, TimeUnit.SECONDS)
                .readTimeout(200, TimeUnit.MILLISECONDS)
                .writeTimeout(1, TimeUnit.SECONDS)
                .callTimeout(500, TimeUnit.MILLISECONDS)
                .build(),
        )
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))

        try {
            fastTimeoutClient.compressPdf(
                config = StoredServerConfig(
                    baseUrl = server.url("/").toString().trimEnd('/'),
                    allowCleartextLocalHttp = true,
                ),
                request = RemoteCompressRequest(
                    inputSource = PdfInputSource { ByteArrayInputStream("%PDF-1.4\n".toByteArray()) },
                    fileName = "slow.pdf",
                    optimizeLevel = 5,
                ),
            )
            fail("Expected REMOTE_TIMEOUT")
        } catch (ex: RemoteApiException) {
            assertEquals(RemoteErrorCode.REMOTE_TIMEOUT, ex.code)
        }
    }

    @Test
    fun rejectsUntrustedSelfSignedHttpsCertificateWithTlsError() {
        val tlsServer = MockWebServer()
        try {
            tlsServer.useHttps(createSelfSignedSslContext().socketFactory, false)
            tlsServer.start()
            tlsServer.enqueue(MockResponse().setResponseCode(200).setBody("""{"status":"UP"}"""))

            try {
                client.checkStatus(
                    StoredServerConfig(
                        baseUrl = tlsServer.url("/").toString().trimEnd('/'),
                        allowCleartextLocalHttp = false,
                    ),
                )
                fail("Expected TLS_ERROR for untrusted self-signed certificate")
            } catch (ex: RemoteApiException) {
                assertEquals(RemoteErrorCode.TLS_ERROR, ex.code)
            }
        } finally {
            runCatching { tlsServer.shutdown() }
        }
    }

    private data class MultipartPart(
        val name: String,
        val bytes: ByteArray,
    )

    private fun List<MultipartPart>.textValues(fieldName: String): List<String> {
        return filter { it.name == fieldName }.map { String(it.bytes, Charsets.UTF_8) }
    }

    private fun parseMultipartParts(contentType: String, bodyBytes: ByteArray): List<MultipartPart> {
        val boundary = contentType.substringAfter("boundary=").trim().trim('"')
        val raw = String(bodyBytes, Charsets.ISO_8859_1)
        val segments = raw.split("--$boundary")
        val parts = mutableListOf<MultipartPart>()
        for (segment in segments) {
            if (segment.isBlank() || segment.startsWith("--")) continue
            val trimmed = segment.removePrefix("\r\n")
            val headerEnd = trimmed.indexOf("\r\n\r\n")
            if (headerEnd < 0) continue
            val headersBlock = trimmed.substring(0, headerEnd)
            val contentRaw = trimmed.substring(headerEnd + 4).removeSuffix("\r\n")
            val nameMatch = Regex("""name="([^"]+)"""").find(headersBlock) ?: continue
            parts.add(
                MultipartPart(
                    name = nameMatch.groupValues[1],
                    bytes = contentRaw.toByteArray(Charsets.ISO_8859_1),
                ),
            )
        }
        return parts
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun createSelfSignedSslContext(): SSLContext {
        val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val now = System.currentTimeMillis()
        val subject = X500Name("CN=localhost")
        val certBuilder = JcaX509v3CertificateBuilder(
            subject,
            BigInteger.valueOf(now),
            Date(now - 60_000L),
            Date(now + 86_400_000L),
            subject,
            keyPair.public,
        )
        val signer = JcaContentSignerBuilder("SHA256withRSA").build(keyPair.private)
        val cert = JcaX509CertificateConverter().getCertificate(certBuilder.build(signer))

        val keyStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setKeyEntry("server", keyPair.private, charArrayOf(), arrayOf(cert))
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(keyStore, charArrayOf())
        }
        return SSLContext.getInstance("TLS").apply {
            init(kmf.keyManagers, null, null)
        }
    }
}
