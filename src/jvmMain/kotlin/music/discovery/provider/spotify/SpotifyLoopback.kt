package music.discovery.provider.spotify

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration

private const val LISTENER_BACKLOG = 4
private const val ACCEPTED = 200
private const val BAD_REQUEST = 400
private const val GONE = 410

internal class SpotifyLoopback private constructor(
    private val server: HttpServer,
    val pkce: SpotifyPkce,
) : AutoCloseable {
    private val callback = AtomicReference(Use.Available)
    private val waiter = AtomicReference(Use.Available)
    private val reply = Channel<AuthorizationReturn>(capacity = 1, onUndeliveredElement = ::erase)

    suspend fun await(timeout: Duration): AuthorizationReturn {
        require(timeout.isPositive() && timeout.isFinite())
        if (!waiter.compareAndSet(Use.Available, Use.Used)) return AuthorizationReturn.Closed
        return try {
            withTimeoutOrNull(timeout) {
                reply.receiveCatching().getOrNull() ?: AuthorizationReturn.Closed
            } ?: AuthorizationReturn.TimedOut
        } finally {
            reply.cancel()
        }
    }

    override fun close() {
        callback.set(Use.Used)
        reply.cancel()
        server.stop(0)
        pkce.close()
    }

    private fun dispatch(exchange: HttpExchange) {
        try {
            val result = fromBrowser(exchange)
            val status = publish(result)
            exchange.headersForResponse()
            val message =
                when (status) {
                    ACCEPTED -> "You may return to Music Discovery."
                    else -> "This callback was not accepted."
                }
            val bytes = message.encodeToByteArray()
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        } finally {
            exchange.close()
        }
    }

    private fun fromBrowser(exchange: HttpExchange): AuthorizationReturn {
        val localHost = "127.0.0.1:${server.address.port}"
        return if (exchange.requestMethod == "GET" && exchange.requestHeaders.getFirst("Host") == localHost) {
            pkce.accept(exchange.requestURI)
        } else {
            AuthorizationReturn.Unrecognized
        }
    }

    private fun publish(result: AuthorizationReturn): Int =
        when {
            result == AuthorizationReturn.Unrecognized -> {
                BAD_REQUEST
            }

            callback.compareAndSet(Use.Available, Use.Used) && reply.trySend(result).isSuccess -> {
                ACCEPTED
            }

            else -> {
                erase(result)
                GONE
            }
        }

    companion object {
        fun open(clientId: String): SpotifyLoopback {
            require(isSpotifyClientId(clientId))
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), LISTENER_BACKLOG)
            return try {
                val loopback = SpotifyLoopback(server, SpotifyPkce.create(clientId, server.address.port))
                server.createContext(SPOTIFY_CALLBACK_PATH, loopback::dispatch)
                server.start()
                loopback
            } catch (error: IllegalArgumentException) {
                server.stop(0)
                throw error
            }
        }
    }
}

private enum class Use { Available, Used }

private fun HttpExchange.headersForResponse() {
    responseHeaders.set("Content-Type", "text/plain; charset=UTF-8")
    responseHeaders.set("Content-Security-Policy", "default-src 'none'")
    responseHeaders.set("Referrer-Policy", "no-referrer")
    responseHeaders.set("Cache-Control", "no-store")
}

private fun erase(result: AuthorizationReturn) {
    if (result is AuthorizationReturn.Granted) result.code.close()
}
