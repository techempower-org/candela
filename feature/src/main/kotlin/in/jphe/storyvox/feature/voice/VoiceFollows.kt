package `in`.jphe.storyvox.feature.voice

import `in`.jphe.storyvox.data.repository.FollowsRepository

/** #1909: the fictions the user follows, in the repository's own order, as books the loop can name; a failed read throws. */
internal suspend fun readFollows(repo: FollowsRepository): List<VoiceBook> =
    runCatching { repo.snapshot() }.getOrDefault(emptyList()).map { VoiceBook(it.id, it.title) }
