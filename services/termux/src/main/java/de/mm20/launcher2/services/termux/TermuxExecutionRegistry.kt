package de.mm20.launcher2.services.termux

import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

internal data class PendingTermuxExecution(
    val token: String,
    val requestCode: Int,
    val extensionId: String,
    val requestId: String,
    val scriptName: String,
    val createdAtMs: Long,
    val expiresAtMs: Long,
    val onComplete: (TermuxCommandResult) -> Unit,
)

internal class TermuxExecutionRegistry(
    private val clock: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
) {
    private val pending = ConcurrentHashMap<String, PendingTermuxExecution>()
    private val nextRequestCode = AtomicInteger(10_000)

    fun register(
        extensionId: String,
        requestId: String,
        scriptName: String,
        timeoutMs: Long,
        onComplete: (TermuxCommandResult) -> Unit,
    ): PendingTermuxExecution {
        purgeExpired()
        if (pending.size >= MAX_PENDING_EXECUTIONS) {
            throw IllegalStateException(
                "Too many pending Termux executions (max=$MAX_PENDING_EXECUTIONS)"
            )
        }
        val clampedTimeout = timeoutMs.coerceIn(
            TermuxConstants.MIN_TIMEOUT_MS,
            TermuxConstants.MAX_TIMEOUT_MS,
        )
        val now = clock()
        val token = generateToken()
        val requestCode = allocateRequestCode()
        val execution = PendingTermuxExecution(
            token = token,
            requestCode = requestCode,
            extensionId = extensionId,
            requestId = requestId,
            scriptName = scriptName,
            createdAtMs = now,
            expiresAtMs = now + clampedTimeout,
            onComplete = onComplete,
        )
        pending[token] = execution
        return execution
    }

    fun consume(token: String?): PendingTermuxExecution? {
        if (token.isNullOrBlank()) return null
        val execution = pending.remove(token) ?: return null
        return if (clock() > execution.expiresAtMs) null else execution
    }

    fun expire(token: String): PendingTermuxExecution? {
        return pending.remove(token)
    }

    fun purgeExpired(): Int {
        val now = clock()
        var removed = 0
        val iterator = pending.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (now > entry.value.expiresAtMs) {
                if (pending.remove(entry.key, entry.value)) {
                    removed++
                }
            }
        }
        return removed
    }

    fun activeCount(): Int = pending.size

    private fun generateToken(): String {
        val bytes = ByteArray(TOKEN_BYTE_LENGTH)
        random.nextBytes(bytes)
        val hex = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val value = bytes[i].toInt() and 0xFF
            hex[i * 2] = HEX_CHARS[value ushr 4]
            hex[i * 2 + 1] = HEX_CHARS[value and 0x0F]
        }
        return String(hex)
    }

    private fun allocateRequestCode(): Int {
        val raw = nextRequestCode.getAndIncrement()
        return if (raw > 0) raw else {
            nextRequestCode.set(10_001)
            10_000
        }
    }

    companion object {
        const val MAX_PENDING_EXECUTIONS = 64
        private const val TOKEN_BYTE_LENGTH = 32
        private val HEX_CHARS = "0123456789abcdef".toCharArray()
    }
}
