package de.mm20.launcher2.services.shizuku

object ShizukuValidator {
    const val MAX_PACKAGE_NAME_LENGTH = 255
    const val MAX_CLASS_NAME_LENGTH = 512

    val PACKAGE_NAME_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$")
    val CLASS_NAME_REGEX = Regex("^\\.?[a-zA-Z_\$][a-zA-Z0-9_\$]*(\\.[a-zA-Z_\$][a-zA-Z0-9_\$]*)*$")

    fun validatePackageName(packageName: String): String {
        if (packageName.isEmpty() || packageName.length > MAX_PACKAGE_NAME_LENGTH) {
            throw IllegalArgumentException("Invalid package name length: '$packageName'")
        }
        if (!PACKAGE_NAME_REGEX.matches(packageName)) {
            throw IllegalArgumentException("Invalid package name format: '$packageName'")
        }
        return packageName
    }

    fun validateClassName(className: String): String {
        if (className.isEmpty() || className.length > MAX_CLASS_NAME_LENGTH) {
            throw IllegalArgumentException("Invalid class name length: '$className'")
        }
        if (className.contains("..")) {
            throw IllegalArgumentException("Invalid class name containing '..': '$className'")
        }
        if (!CLASS_NAME_REGEX.matches(className)) {
            throw IllegalArgumentException("Invalid class name format: '$className'")
        }
        return className
    }

    fun normalizeComponent(packageName: String, className: String): String {
        val validPkg = validatePackageName(packageName)
        val validCls = validateClassName(className)
        val fullClassName = if (validCls.startsWith(".")) "$validPkg$validCls" else validCls
        return "$validPkg/$fullClassName"
    }

    fun parseAndNormalizeComponent(flattened: String): Pair<String, String> {
        val slashIndex = flattened.indexOf('/')
        if (slashIndex <= 0 || slashIndex != flattened.lastIndexOf('/')) {
            throw IllegalArgumentException("Invalid component format: '$flattened'")
        }
        val pkg = flattened.substring(0, slashIndex)
        val cls = flattened.substring(slashIndex + 1)
        val normalized = normalizeComponent(pkg, cls)
        val resolvedCls = normalized.substringAfter('/')
        return pkg to resolvedCls
    }

    fun requireAllowedPackage(
        packageName: String,
        allowedPackages: Set<String>,
    ): String {
        val validPkg = validatePackageName(packageName)
        if (validPkg !in allowedPackages) {
            throw SecurityException("Package '$validPkg' is not in the approved Shizuku allowlist")
        }
        return validPkg
    }

    fun requireAllowedComponent(
        packageName: String,
        className: String,
        allowedComponents: Set<String>,
    ): Pair<String, String> {
        val canonicalRequested = normalizeComponent(packageName, className)
        val canonicalAllowed = allowedComponents.mapNotNullTo(HashSet(allowedComponents.size)) { entry ->
            try {
                val (pkg, cls) = parseAndNormalizeComponent(entry)
                "$pkg/$cls"
            } catch (_: IllegalArgumentException) {
                null
            }
        }
        if (canonicalRequested !in canonicalAllowed) {
            throw SecurityException(
                "Component '$canonicalRequested' is not in the approved Shizuku allowlist"
            )
        }
        return canonicalRequested.substringBefore('/') to canonicalRequested.substringAfter('/')
    }
}
