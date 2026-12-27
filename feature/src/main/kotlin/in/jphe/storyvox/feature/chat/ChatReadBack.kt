package `in`.jphe.storyvox.feature.chat

/**
 * Voice-first slice 6 (Flow 5949d2d0): the one rule for reading a chat reply aloud on its own. The caller checks that the
 * reply finished cleanly; this decides what is spoken: the trimmed reply, or nothing when auto read-back is off or the
 * reply says nothing.
 */
internal object ChatReadBack {
    fun textToSpeak(auto: Boolean, reply: String): String? =
        if (auto) reply.trim().takeIf { it.isNotEmpty() } else null
}
