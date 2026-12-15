package com.ghadd.feature.vpn

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** A DNS-over-HTTPS resolver and the IP addresses of its host, so we never resolve the host itself. */
data class DohEndpoint(
    val url: String,
    val bootstrapIps: List<String>,
) {
    val host: String get() = url.toHttpUrl().host
}

/** Upstream resolvers (decision 0028). Both are non-filtering and do not send the client subnet (ECS). */
object DohEndpoints {
    val CLOUDFLARE =
        DohEndpoint(
            "https://cloudflare-dns.com/dns-query",
            listOf("1.1.1.1", "1.0.0.1", "2606:4700:4700::1111", "2606:4700:4700::1001"),
        )

    /** Quad9 without its threat blocklist. */
    val QUAD9_UNFILTERED =
        DohEndpoint(
            "https://dns10.quad9.net/dns-query",
            listOf("9.9.9.10", "149.112.112.10", "2620:fe::10", "2620:fe::fe:10"),
        )

    /** The first is the default; the next ones are fallbacks in order. */
    val DEFAULT: List<DohEndpoint> = listOf(CLOUDFLARE, QUAD9_UNFILTERED)
}

/**
 * RFC 8484 upstream: POSTs the query as `application/dns-message`. Tries the endpoint that worked
 * last, then the others in order. Our app is excluded from the VPN, so these sockets never loop.
 */
class DohUpstream(
    private val client: OkHttpClient,
    private val endpoints: List<HttpUrl>,
) : DnsUpstream {
    init {
        require(endpoints.isNotEmpty()) { "No DoH endpoint" }
    }

    @Volatile private var preferred = 0

    override suspend fun exchange(query: ByteArray): ByteArray {
        val first = preferred
        var failure: IOException? = null
        for (i in endpoints.indices) {
            val index = (first + i) % endpoints.size
            try {
                val answer = post(endpoints[index], query)
                preferred = index
                return answer
            } catch (e: IOException) {
                failure = e
            }
        }
        throw failure ?: IOException("No DoH endpoint")
    }

    private suspend fun post(
        url: HttpUrl,
        query: ByteArray,
    ): ByteArray {
        val request =
            Request
                .Builder()
                .url(url)
                .header("Accept", DNS_MESSAGE)
                .post(query.toRequestBody(DNS_MESSAGE_TYPE))
                .build()
        val call = client.newCall(request)
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(
                        call: Call,
                        e: IOException,
                    ) = continuation.resumeWithException(e)

                    override fun onResponse(
                        call: Call,
                        response: Response,
                    ) {
                        val result = runCatching { response.use { read(it) } }
                        result.fold(continuation::resume, continuation::resumeWithException)
                    }
                },
            )
        }
    }

    private fun read(response: Response): ByteArray {
        if (!response.isSuccessful) throw IOException("DoH HTTP ${response.code}")
        val type = response.body.contentType()
        if (type == null || "${type.type}/${type.subtype}" != DNS_MESSAGE) throw IOException("DoH content type $type")
        val source = response.body.source()
        if (source.request(MAX_MESSAGE + 1L)) throw IOException("DoH answer too large")
        return source.readByteArray()
    }

    companion object {
        private const val DNS_MESSAGE = "application/dns-message"
        private val DNS_MESSAGE_TYPE = DNS_MESSAGE.toMediaType()
        private const val MAX_MESSAGE = 65_535

        /** Timeout for one query to one endpoint. A failed endpoint then costs at most this. */
        const val CALL_TIMEOUT_SECONDS = 4L

        /** Builds the upstream for [endpoints], with their bootstrap IPs, on top of [base]. */
        fun create(
            base: OkHttpClient,
            endpoints: List<DohEndpoint> = DohEndpoints.DEFAULT,
        ): DohUpstream {
            val dispatcher =
                Dispatcher().apply {
                    // Every query goes to one host, so the default of 5 per host would queue them.
                    maxRequests = MAX_IN_FLIGHT
                    maxRequestsPerHost = MAX_IN_FLIGHT
                }
            val client =
                base
                    .newBuilder()
                    .dns(BootstrapDns.of(endpoints))
                    .dispatcher(dispatcher)
                    .connectTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    .build()
            return DohUpstream(client, endpoints.map { it.url.toHttpUrl() })
        }

        /** Same bound as the tunnel's in-flight queries. */
        const val MAX_IN_FLIGHT = 64
    }
}
