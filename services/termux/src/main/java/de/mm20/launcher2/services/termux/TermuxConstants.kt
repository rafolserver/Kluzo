package de.mm20.launcher2.services.termux

object TermuxConstants {
    const val TERMUX_PACKAGE_NAME = "com.termux"
    const val RUN_COMMAND_SERVICE_NAME = "com.termux.app.RunCommandService"
    const val PERMISSION_RUN_COMMAND = "com.termux.permission.RUN_COMMAND"

    const val ACTION_RUN_COMMAND = "com.termux.RUN_COMMAND"
    const val EXTRA_COMMAND_PATH = "com.termux.RUN_COMMAND_PATH"
    const val EXTRA_ARGUMENTS = "com.termux.RUN_COMMAND_ARGUMENTS"
    const val EXTRA_WORKDIR = "com.termux.RUN_COMMAND_WORKDIR"
    const val EXTRA_BACKGROUND = "com.termux.RUN_COMMAND_BACKGROUND"
    const val EXTRA_SESSION_ACTION = "com.termux.RUN_COMMAND_SESSION_ACTION"
    const val EXTRA_COMMAND_LABEL = "com.termux.RUN_COMMAND_COMMAND_LABEL"
    const val EXTRA_COMMAND_DESCRIPTION = "com.termux.RUN_COMMAND_COMMAND_DESCRIPTION"
    const val EXTRA_PENDING_INTENT = "com.termux.RUN_COMMAND_PENDING_INTENT"

    const val EXTRA_PLUGIN_RESULT_BUNDLE = "result"
    const val EXTRA_PLUGIN_RESULT_BUNDLE_STDOUT = "stdout"
    const val EXTRA_PLUGIN_RESULT_BUNDLE_STDERR = "stderr"
    const val EXTRA_PLUGIN_RESULT_BUNDLE_EXIT_CODE = "exitCode"
    const val EXTRA_PLUGIN_RESULT_BUNDLE_ERR = "err"
    const val EXTRA_PLUGIN_RESULT_BUNDLE_ERRMSG = "errmsg"
    const val EXTRA_PLUGIN_RESULT_BUNDLE_STDOUT_ORIGINAL_LENGTH = "stdout_original_length"
    const val EXTRA_PLUGIN_RESULT_BUNDLE_STDERR_ORIGINAL_LENGTH = "stderr_original_length"

    const val KLUZO_SCRIPTS_DIR = "/data/data/com.termux/files/home/.kluzo-scripts"
    const val SESSION_ACTION_SWITCH_AND_OPEN = "0"

    const val ACTION_TERMUX_RESULT = "de.mm20.launcher2.services.termux.ACTION_TERMUX_RESULT"
    const val EXTRA_EXECUTION_TOKEN = "de.mm20.launcher2.services.termux.EXTRA_EXECUTION_TOKEN"

    const val MAX_OUTPUT_BYTES = 64 * 1024
    const val MAX_ARGUMENTS_COUNT = 64
    const val MAX_ARGUMENTS_TOTAL_BYTES = 64 * 1024
    const val MAX_SCRIPT_NAME_LENGTH = 128

    const val DEFAULT_TIMEOUT_MS = 30_000L
    const val MIN_TIMEOUT_MS = 1_000L
    const val MAX_TIMEOUT_MS = 300_000L

    const val ERR_OK = -1 // Activity.RESULT_OK
    const val ERR_TIMEOUT = -2
}
