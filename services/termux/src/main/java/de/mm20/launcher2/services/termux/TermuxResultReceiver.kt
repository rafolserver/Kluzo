package de.mm20.launcher2.services.termux

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import org.koin.core.context.GlobalContext

object TermuxResultParser {
    fun parse(
        exitCode: Int,
        rawStdout: String?,
        rawStderr: String?,
        errCode: Int,
        rawErrmsg: String?,
        stdoutOriginalLength: Int? = null,
        stderrOriginalLength: Int? = null,
    ): TermuxCommandResult {
        val stdoutSource = rawStdout.orEmpty()
        val stderrSource = rawStderr.orEmpty()
        val errmsgSource = rawErrmsg.orEmpty()

        val (stdout, stdoutCutLocally) = TermuxScriptValidator.truncateUtf8(
            stdoutSource,
            TermuxConstants.MAX_OUTPUT_BYTES,
        )
        val (stderr, stderrCutLocally) = TermuxScriptValidator.truncateUtf8(
            stderrSource,
            TermuxConstants.MAX_OUTPUT_BYTES,
        )
        val (errmsg, _) = TermuxScriptValidator.truncateUtf8(
            errmsgSource,
            TermuxConstants.MAX_OUTPUT_BYTES,
        )

        val stdoutTruncated = stdoutCutLocally ||
            (stdoutOriginalLength != null && stdoutOriginalLength > stdoutSource.length)
        val stderrTruncated = stderrCutLocally ||
            (stderrOriginalLength != null && stderrOriginalLength > stderrSource.length)

        return TermuxCommandResult(
            exitCode = exitCode,
            stdout = stdout,
            stderr = stderr,
            errCode = errCode,
            errmsg = errmsg,
            timedOut = false,
            stdoutTruncated = stdoutTruncated,
            stderrTruncated = stderrTruncated,
        )
    }

    fun parseBundle(bundle: Bundle?): TermuxCommandResult {
        if (bundle == null) {
            return TermuxCommandResult(
                exitCode = -1,
                stdout = "",
                stderr = "",
                errCode = 1,
                errmsg = "Missing Termux result bundle",
                timedOut = false,
                stdoutTruncated = false,
                stderrTruncated = false,
            )
        }
        return parse(
            exitCode = bundle.getInt(TermuxConstants.EXTRA_PLUGIN_RESULT_BUNDLE_EXIT_CODE, -1),
            rawStdout = bundle.getString(TermuxConstants.EXTRA_PLUGIN_RESULT_BUNDLE_STDOUT),
            rawStderr = bundle.getString(TermuxConstants.EXTRA_PLUGIN_RESULT_BUNDLE_STDERR),
            errCode = bundle.getInt(
                TermuxConstants.EXTRA_PLUGIN_RESULT_BUNDLE_ERR,
                TermuxConstants.ERR_OK,
            ),
            rawErrmsg = bundle.getString(TermuxConstants.EXTRA_PLUGIN_RESULT_BUNDLE_ERRMSG),
            stdoutOriginalLength = readOptionalInt(
                bundle,
                TermuxConstants.EXTRA_PLUGIN_RESULT_BUNDLE_STDOUT_ORIGINAL_LENGTH,
            ),
            stderrOriginalLength = readOptionalInt(
                bundle,
                TermuxConstants.EXTRA_PLUGIN_RESULT_BUNDLE_STDERR_ORIGINAL_LENGTH,
            ),
        )
    }

    @Suppress("DEPRECATION")
    private fun readOptionalInt(bundle: Bundle, key: String): Int? {
        if (!bundle.containsKey(key)) return null
        return when (val value = bundle.get(key)) {
            is Int -> value
            is Long -> value.toInt()
            is String -> value.toIntOrNull()
            else -> null
        }
    }
}

/**
 * Non-exported receiver (`android:exported="false"`) invoked via explicit PendingIntent from Termux.
 * Validates the one-shot cryptographic execution token through [TermuxResultDispatcher].
 */
class TermuxResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        if (intent?.action != TermuxConstants.ACTION_TERMUX_RESULT) return
        val token = intent.getStringExtra(TermuxConstants.EXTRA_EXECUTION_TOKEN) ?: return
        val resultBundle = intent.getBundleExtra(TermuxConstants.EXTRA_PLUGIN_RESULT_BUNDLE)
        val result = TermuxResultParser.parseBundle(resultBundle)
        val dispatcher = GlobalContext.getOrNull()?.getOrNull<TermuxResultDispatcher>() ?: return
        dispatcher.onResultReceived(token, result)
    }
}
