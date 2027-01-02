package de.mm20.launcher2.extensions

object ExtensionConstants {
    const val SUPPORTED_SCHEMA_VERSION = 1
    const val SUPPORTED_ENGINE_API_VERSION = 1

    const val MAX_KPACK_COMPRESSED_BYTES = 5L * 1024L * 1024L
    const val MAX_KPACK_UNCOMPRESSED_BYTES = 5L * 1024L * 1024L
    const val MAX_KPACK_ENTRY_COUNT = 64

    const val MAX_MANIFEST_BYTES = 256 * 1024
    const val MAX_MAIN_JS_BYTES = 2 * 1024 * 1024
    const val MAX_SVG_ASSET_BYTES = 64 * 1024
    const val MAX_STATE_BYTES = 5 * 1024 * 1024

    const val DEFAULT_EXECUTION_TIMEOUT_MS = 250L
    const val DEFAULT_HEAP_LIMIT_BYTES = 8L * 1024L * 1024L
    const val MAX_HEAP_LIMIT_BYTES = 16L * 1024L * 1024L
    const val DEFAULT_MAX_STACK_SIZE_BYTES = 512L * 1024L
    const val DEFAULT_IDLE_TIMEOUT_MS = 60_000L

    const val MAX_TOAST_LENGTH = 200
    const val TOAST_MIN_INTERVAL_MS = 1_500L

    const val EXTENSIONS_DIR_NAME = "extensions"
    const val REGISTRY_FILE_NAME = "registry.json"
    const val PACKAGE_DIR_NAME = "pkg"
    const val PACKAGE_STAGING_DIR_NAME = "pkg_staging"
    const val PACKAGE_BACKUP_DIR_NAME = "pkg_backup"
    const val STATE_FILE_NAME = "state.json"
    const val SETTINGS_FILE_NAME = "settings.json"

    const val MANIFEST_ENTRY = "manifest.json"
    const val MAIN_JS_ENTRY = "main.js"
    const val ASSETS_DIR_PREFIX = "assets/"
    const val MAIN_MODULE_NAME = "extension/main.js"

    val FORBIDDEN_URI_SCHEMES = setOf("javascript", "vbscript", "data", "file", "content")
    val ALLOWED_INTENT_ACTIONS = setOf("android.intent.action.VIEW", "android.intent.action.MAIN")
}
