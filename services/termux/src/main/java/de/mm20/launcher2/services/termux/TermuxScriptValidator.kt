package de.mm20.launcher2.services.termux

object TermuxScriptValidator {
    val SCRIPT_NAME_REGEX = Regex("^[a-zA-Z0-9._-]+\\.(sh|py)$")

    fun validateScriptName(scriptName: String): String {
        if (scriptName.isBlank() || scriptName.length > TermuxConstants.MAX_SCRIPT_NAME_LENGTH) {
            throw IllegalArgumentException("Invalid script name length: '$scriptName'")
        }
        if (scriptName.contains('/') || scriptName.contains('\\') || scriptName.contains("..")) {
            throw IllegalArgumentException("Invalid path characters in script name: '$scriptName'")
        }
        if (scriptName.startsWith('.')) {
            throw IllegalArgumentException("Script name must not start with '.': '$scriptName'")
        }
        if (!SCRIPT_NAME_REGEX.matches(scriptName)) {
            throw IllegalArgumentException(
                "Script name '$scriptName' must match ${SCRIPT_NAME_REGEX.pattern}"
            )
        }
        return scriptName
    }

    fun resolveScriptPath(scriptName: String): String {
        val validName = validateScriptName(scriptName)
        return "${TermuxConstants.KLUZO_SCRIPTS_DIR}/$validName"
    }

    fun requireAllowedScript(scriptName: String, allowedScripts: Set<String>): String {
        val validName = validateScriptName(scriptName)
        if (validName !in allowedScripts) {
            throw SecurityException(
                "Termux script '$validName' is not in the approved allowlist"
            )
        }
        return validName
    }

    fun validateArguments(arguments: List<String>): Array<String> {
        if (arguments.size > TermuxConstants.MAX_ARGUMENTS_COUNT) {
            throw IllegalArgumentException(
                "Too many arguments (${arguments.size}); maximum is ${TermuxConstants.MAX_ARGUMENTS_COUNT}"
            )
        }
        var totalBytes = 0
        for (arg in arguments) {
            if (arg.indexOf('\u0000') >= 0) {
                throw IllegalArgumentException("Argument must not contain NUL bytes")
            }
            totalBytes += arg.toByteArray(Charsets.UTF_8).size
            if (totalBytes > TermuxConstants.MAX_ARGUMENTS_TOTAL_BYTES) {
                throw IllegalArgumentException(
                    "Arguments exceed maximum total size of ${TermuxConstants.MAX_ARGUMENTS_TOTAL_BYTES} bytes"
                )
            }
        }
        return arguments.toTypedArray()
    }

    /**
     * Truncates [text] so its UTF-8 encoding is at most [maxBytes] bytes without splitting
     * multi-byte UTF-8 sequences or UTF-16 surrogate pairs.
     */
    fun truncateUtf8(
        text: String,
        maxBytes: Int = TermuxConstants.MAX_OUTPUT_BYTES,
    ): Pair<String, Boolean> {
        if (maxBytes <= 0) {
            return "" to text.isNotEmpty()
        }
        var byteCount = 0
        var index = 0
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            val charCount = Character.charCount(codePoint)
            val cpBytes = when {
                codePoint <= 0x7F -> 1
                codePoint <= 0x7FF -> 2
                codePoint <= 0xFFFF -> 3
                else -> 4
            }
            if (byteCount + cpBytes > maxBytes) {
                return text.substring(0, index) to true
            }
            byteCount += cpBytes
            index += charCount
        }
        return text to false
    }
}
