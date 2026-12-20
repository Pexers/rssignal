package com.pexers.rssignal.core

private val SEMVER_RE = Regex("""^v?(\d+)\.(\d+)\.(\d+)$""")

data class SemVer(val major: Int, val minor: Int, val patch: Int) : Comparable<SemVer> {
    override fun compareTo(other: SemVer): Int = when {
        major != other.major -> major.compareTo(other.major)
        minor != other.minor -> minor.compareTo(other.minor)
        else -> patch.compareTo(other.patch)
    }

    override fun toString(): String = "$major.$minor.$patch"
}

/** Parses strict SemVer tags like "v1.2.3" or "1.2.3". Returns null for dev/pre-release tags. */
fun parseSemVer(version: String?): SemVer? {
    val m = SEMVER_RE.matchEntire(version?.trim().orEmpty()) ?: return null
    val major = m.groupValues[1].toIntOrNull() ?: return null
    val minor = m.groupValues[2].toIntOrNull() ?: return null
    val patch = m.groupValues[3].toIntOrNull() ?: return null
    return SemVer(major, minor, patch)
}

/**
 * True when [candidate] is a valid release SemVer strictly newer than [current].
 * Dev builds (e.g. "0.0.0-dev") return false so local debug installs are not prompted to self-update.
 */
fun isNewerVersion(current: String?, candidate: String?): Boolean {
    val cur = parseSemVer(current) ?: return false
    val cand = parseSemVer(candidate) ?: return false
    return cand > cur
}
