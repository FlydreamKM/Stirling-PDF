package dev.flydreamkm.stirlingpdf.remote

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.util.Locale

data class ValidatedServerUrl(
    val normalizedUrl: String,
    val scheme: String,
    val host: String,
    val isPrivateLocalHost: Boolean,
)

/**
 * Enforces HTTPS-by-default for Stirling-PDF remote requests.
 * Cleartext HTTP is rejected for public hosts unconditionally and permitted for
 * localhost, mDNS `*.local`, and RFC 1918 / loopback / ULA LAN hosts only when
 * explicitly enabled by the user.
 */
object UrlSecurityPolicy {

    fun validate(
        rawUrl: String?,
        allowCleartextLocalHttp: Boolean,
    ): ValidatedServerUrl {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            throw RemoteApiException(
                code = RemoteErrorCode.INVALID_SERVER_URL,
                message = "请输入有效的 Stirling-PDF 服务器地址。",
            )
        }
        if (trimmed.any { it.isWhitespace() || it.code < 0x20 || it.code == 0x7F }) {
            throw RemoteApiException(
                code = RemoteErrorCode.INVALID_SERVER_URL,
                message = "服务器地址不能包含空白或控制字符。",
            )
        }

        val httpUrl = trimmed.toHttpUrlOrNull()
            ?: throw RemoteApiException(
                code = RemoteErrorCode.INVALID_SERVER_URL,
                message = "服务器地址格式无效，仅支持 https:// 或局域网 http:// 地址。",
            )

        if (httpUrl.username.isNotEmpty() || httpUrl.password.isNotEmpty()) {
            throw RemoteApiException(
                code = RemoteErrorCode.INVALID_SERVER_URL,
                message = "服务器地址不能内嵌用户名或密码，请改用 X-API-KEY 配置。",
            )
        }
        if (httpUrl.query != null || httpUrl.fragment != null) {
            throw RemoteApiException(
                code = RemoteErrorCode.INVALID_SERVER_URL,
                message = "服务器基础地址不能包含查询参数或锚点。",
            )
        }

        return validateHttpUrl(httpUrl, allowCleartextLocalHttp)
    }

    fun validateRequestUrl(
        rawUrl: String,
        allowCleartextLocalHttp: Boolean,
    ): ValidatedServerUrl {
        val httpUrl = rawUrl.toHttpUrlOrNull()
            ?: throw RemoteApiException(
                code = RemoteErrorCode.INVALID_SERVER_URL,
                message = "请求地址格式无效。",
            )
        if (httpUrl.username.isNotEmpty() || httpUrl.password.isNotEmpty()) {
            throw RemoteApiException(
                code = RemoteErrorCode.INVALID_SERVER_URL,
                message = "请求地址不能包含内嵌凭据。",
            )
        }
        return validateHttpUrl(httpUrl, allowCleartextLocalHttp)
    }

    private fun validateHttpUrl(
        httpUrl: okhttp3.HttpUrl,
        allowCleartextLocalHttp: Boolean,
    ): ValidatedServerUrl {
        val host = httpUrl.host
        val isPrivateLocal = isPrivateLanOrLocalHost(host)
        val normalized = httpUrl.toString().trimEnd('/')

        return when (httpUrl.scheme) {
            "https" -> ValidatedServerUrl(
                normalizedUrl = normalized,
                scheme = "https",
                host = host,
                isPrivateLocalHost = isPrivateLocal,
            )
            "http" -> {
                if (!isPrivateLocal) {
                    throw RemoteApiException(
                        code = RemoteErrorCode.CLEARTEXT_HTTP_PUBLIC_FORBIDDEN,
                        message = "公网地址禁止使用明文 HTTP，请改用 HTTPS。",
                        details = mapOf("host" to host),
                    )
                }
                if (!allowCleartextLocalHttp) {
                    throw RemoteApiException(
                        code = RemoteErrorCode.CLEARTEXT_HTTP_DISABLED,
                        message = "当前地址为局域网/本地 HTTP，请先在服务器设置中明确开启“允许局域网/本地 HTTP”。",
                        details = mapOf("host" to host),
                    )
                }
                ValidatedServerUrl(
                    normalizedUrl = normalized,
                    scheme = "http",
                    host = host,
                    isPrivateLocalHost = true,
                )
            }
            else -> throw RemoteApiException(
                code = RemoteErrorCode.INVALID_SERVER_URL,
                message = "不支持的协议：${httpUrl.scheme}，仅支持 HTTPS 或受限局域网 HTTP。",
            )
        }
    }

    fun isPrivateLanOrLocalHost(rawHost: String): Boolean {
        val host = rawHost
            .trim()
            .removePrefix("[")
            .removeSuffix("]")
            .trimEnd('.')
            .lowercase(Locale.ROOT)

        if (host.isEmpty()) {
            return false
        }
        if (host == "localhost") {
            return true
        }
        if (host.endsWith(".local")) {
            val prefix = host.removeSuffix(".local")
            return prefix.isNotEmpty() && !prefix.startsWith('.') && !prefix.endsWith('.') && !prefix.contains("..")
        }

        val ipv4 = parseIpv4Bytes(host)
        if (ipv4 != null) {
            return isPrivateOrLoopbackIpv4(ipv4)
        }

        if (host.contains(':')) {
            return isPrivateOrLoopbackIpv6(host)
        }

        return false
    }

    private fun parseIpv4Bytes(host: String): IntArray? {
        val parts = host.split('.')
        if (parts.size != 4) {
            return null
        }
        val octets = IntArray(4)
        for (i in 0 until 4) {
            val part = parts[i]
            if (part.isEmpty() || part.length > 3 || !part.all { it in '0'..'9' }) {
                return null
            }
            val value = part.toIntOrNull() ?: return null
            if (value !in 0..255) {
                return null
            }
            octets[i] = value
        }
        return octets
    }

    private fun isPrivateOrLoopbackIpv4(octets: IntArray): Boolean {
        val a = octets[0]
        val b = octets[1]
        return when {
            a == 127 -> true // 127.0.0.0/8 loopback
            a == 10 -> true // 10.0.0.0/8 RFC 1918
            a == 172 && b in 16..31 -> true // 172.16.0.0/12 RFC 1918
            a == 192 && b == 168 -> true // 192.168.0.0/16 RFC 1918
            else -> false
        }
    }

    private fun isPrivateOrLoopbackIpv6(host: String): Boolean {
        // Reject any non-literal character before calling InetAddress.getByName so DNS is never queried.
        if (!host.all { it in '0'..'9' || it in 'a'..'f' || it == ':' || it == '.' }) {
            return false
        }
        val address = runCatching { InetAddress.getByName("[$host]") }.getOrNull() ?: return false
        return when (address) {
            is Inet4Address -> {
                val bytes = address.address
                isPrivateOrLoopbackIpv4(
                    intArrayOf(
                        bytes[0].toInt() and 0xFF,
                        bytes[1].toInt() and 0xFF,
                        bytes[2].toInt() and 0xFF,
                        bytes[3].toInt() and 0xFF,
                    ),
                )
            }
            is Inet6Address -> {
                if (address.isLoopbackAddress || address.isLinkLocalAddress) {
                    return true
                }
                val firstByte = address.address[0].toInt() and 0xFF
                (firstByte and 0xFE) == 0xFC // fc00::/7 Unique Local Address (RFC 4193)
            }
            else -> false
        }
    }
}
