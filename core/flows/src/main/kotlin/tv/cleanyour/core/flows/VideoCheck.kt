package tv.cleanyour.core.flows

import java.io.InputStream

// Upgrade Your TV 1.10.4: why a video sent to the TV would not play. A TV's video decoder plays H.264 in its usual
// 4:2:0 profiles (Baseline, Main, High) and HEVC Main and Main 10, but not the "professional" profiles some editors
// and AI video tools export: High 10, High 4:2:2 and High 4:4:4 (H.264), and HEVC range extensions. Such a file is
// sent, and the TV shows only the still picture. This reads the file's codec setup ('avcC' / 'hvcC' box, found by
// scanning, since it may sit at the end of the file) and names the problem, or null when it should play.
object VideoCheck {
    fun problem(input: InputStream): String? = input.use { scan(it) }

    private fun scan(input: InputStream): String? {
        val buf = ByteArray(64 * 1024 + 8)
        var keep = 0
        while (true) {
            val n = input.read(buf, keep, buf.size - keep)
            if (n <= 0) return null
            val end = keep + n
            var i = 0
            while (i + 7 < end) {
                if (buf[i + 1] == 'v'.code.toByte() && buf[i + 2] == 'c'.code.toByte() && buf[i + 3] == 'C'.code.toByte()) {
                    val kind = buf[i].toInt().toChar()
                    if (kind == 'a') return avc(buf[i + 5].toInt() and 0xFF)
                    if (kind == 'h') return hevc(buf[i + 5].toInt() and 0x1F)
                }
                i++
            }
            keep = minOf(8, end)
            System.arraycopy(buf, end - keep, buf, 0, keep)
        }
    }

    // AVCProfileIndication (ISO 14496-10 A.2): 66 Baseline, 77 Main, 88 Extended, 100 High play on a TV.
    internal fun avc(profile: Int): String? = when (profile) {
        66, 77, 88, 100 -> null
        110 -> "it is H.264 High 10 (10-bit colour)"
        122 -> "it is H.264 High 4:2:2"
        244, 44 -> "it is H.264 High 4:4:4"
        else -> null
    }

    // general_profile_idc (ITU-T H.265 A.3): 1 Main, 2 Main 10, 3 Main Still Picture play; 4 and up are range
    // extensions and other profiles a TV's decoder does not have.
    internal fun hevc(profile: Int): String? = if (profile in 1..3 || profile == 0) null else "it is HEVC with a range-extension profile"
}
