package `in`.jphe.storyvox.feature.voice

import `in`.jphe.storyvox.data.db.entity.Shelf

/**
 * Voice-first slice 1 (Flow 5949d2d0, umbrella #1907-#1914): the pure half of the voice loop.
 * The loop is: wake (headset double press or a hold-to-talk tile) -> listen -> [VoiceDialogue.hear]
 * -> speak the one-sentence reply -> do the action. No network, no model beyond the on-device ASR
 * that supplies the words, no always-on mic.
 *
 * Fixed vocabulary on purpose (JP corrects the wording by ear): a phrase is a command only when it
 * matches a whole known phrase, so noise and half-heard speech do nothing. Anything that changes
 * state (anything except a question) is repeated back and needs a spoken yes; "no", "cancel" or
 * silence drops it.
 */
sealed interface VoiceCommand {
    data object Play : VoiceCommand
    data object Pause : VoiceCommand
    data object Next : VoiceCommand
    data object Previous : VoiceCommand
    data class Seek(val seconds: Int) : VoiceCommand            // negative = back
    data class SetSpeed(val speed: Float) : VoiceCommand
    data class SpeedStep(val faster: Boolean) : VoiceCommand
    data class SleepIn(val minutes: Int) : VoiceCommand
    data object SleepEndOfChapter : VoiceCommand
    data object CancelSleep : VoiceCommand
    data object NowPlaying : VoiceCommand
    data object PlayBriefing : VoiceCommand
    data object StopBriefing : VoiceCommand
    data object Help : VoiceCommand
    /** Slice 5: read the newest note aloud. */
    data object ReadLastNote : VoiceCommand
    /** #1909: read the library's titles aloud (a question, never confirmed). */
    data object ReadLibrary : VoiceCommand
    /** #1909: read the switched-on sources aloud (a question, never confirmed). */
    data object ReadSources : VoiceCommand
    /** #1909: read the fictions the user follows aloud (a question, never confirmed). */
    data object ReadFollows : VoiceCommand
    /** #1909: read the shelves and how many books are on each aloud (a question, never confirmed). */
    data object ReadShelves : VoiceCommand
    /** #1911: start recording a note. Handled by the loop through a [NoteRecorder], never confirmed. */
    data object TakeNote : VoiceCommand
    /** #1911: stop and save the note being recorded. */
    data object StopNote : VoiceCommand
    /** Slice 4: play the For-you feed from its top. */
    data object PlayFeed : VoiceCommand
    /** #1908: continue the last-played book where it was left (a book that is not loaded). */
    data object ResumeLast : VoiceCommand
    /** #1909: "add this to my library", as heard; [VoiceDialogue.hear] turns it into [AddToLibrary] for the book playing. */
    data object AddThis : VoiceCommand
    /** #1909: put this book in the library. */
    data class AddToLibrary(val fictionId: String, val title: String) : VoiceCommand
    /** #1909: "take this off my wishlist", as heard; [VoiceDialogue.hear] turns it into [RemoveFromShelf] for the book playing. */
    data class RemoveThisFromShelf(val shelf: Shelf) : VoiceCommand
    /** #1909: take this book off a shelf. */
    data class RemoveFromShelf(val fictionId: String, val title: String, val shelf: Shelf) : VoiceCommand
    /** #1909: "add this to my wishlist", as heard; [VoiceDialogue.hear] turns it into [AddToShelf] for the book playing. */
    data class AddThisToShelf(val shelf: Shelf) : VoiceCommand
    /** #1909: put this book on a shelf (it must be in the library, or its shelf row would never show). */
    data class AddToShelf(val fictionId: String, val title: String, val shelf: Shelf) : VoiceCommand
    /** Slice 3: play a library book picked by title. */
    data class PlayTitle(val fictionId: String, val title: String) : VoiceCommand
}

/** A library book the voice loop may name. */
data class VoiceBook(val id: String, val title: String)

/** A shelf and how many library books are on it, for the spoken answer. */
data class VoiceShelf(val name: String, val count: Int)

/** What a spoken title matched in the library. */
sealed interface TitleChoice {
    data object None : TitleChoice
    data class One(val book: VoiceBook) : TitleChoice
    data class Many(val books: List<VoiceBook>) : TitleChoice
}

object VoiceTitles {
    /** 3 exact, 2 prefix, 1 contains, 0 none, on text already normalised by [VoiceCommandParser.normalise] (the query) and a raw title. */
    fun rank(normalisedQuery: String, title: String): Int {
        val t = VoiceCommandParser.normalise(title)
        return when { t == normalisedQuery -> 3; t.startsWith(normalisedQuery) -> 2; t.contains(normalisedQuery) -> 1; else -> 0 }
    }

    /** Ranks like AutoPlaybackResolver.bestTitleMatch (exact 3, prefix 2, contains 1) on normalised text; the top rank alone counts. */
    fun choose(query: String, books: List<VoiceBook>): TitleChoice {
        val q = VoiceCommandParser.normalise(query)
        if (q.isEmpty()) return TitleChoice.None
        val ranked = books.map { b ->
            b to rank(q, b.title)
        }.filter { it.second > 0 }
        if (ranked.isEmpty()) return TitleChoice.None
        val top = ranked.maxOf { it.second }
        val best = ranked.filter { it.second == top }.map { it.first }.distinctBy { it.id }
        return if (best.size == 1) TitleChoice.One(best[0]) else TitleChoice.Many(best.sortedBy { it.title })
    }
}

/** The newest note as the voice loop may read it; [text] is the body or the transcript. */
data class VoiceNote(val title: String, val text: String?, val transcribing: Boolean)

/** What the player looks like right now: all the loop may say about it. */
data class VoicePlayerFacts(
    val fictionTitle: String? = null,
    val chapterTitle: String? = null,
    val isPlaying: Boolean = false,
    val speed: Float = 1f,
    /** The loaded book's id, or null when none is loaded. */
    val fictionId: String? = null,
)

/** The loop's answer to one utterance. */
sealed interface VoiceTurn {
    /** Speak [text], do nothing else; the dialogue is over. */
    data class Say(val text: String) : VoiceTurn
    /** Speak [text] (a repeat-back), then listen once more for yes or no. */
    data class Confirm(val text: String, val command: VoiceCommand) : VoiceTurn
    /** Do [command], then speak [text]. */
    data class Do(val command: VoiceCommand, val text: String) : VoiceTurn
}

/** The language a heard phrase is parsed in (#1920 item 3). English is the default everywhere. */
enum class VoiceLanguage { English, Spanish }

object VoiceCommandParser {
    private val FILLER = setOf("please", "now", "the", "a", "my", "to", "for", "me", "hey", "candela", "okay", "ok")
    private val NUMBERS = mapOf(
        "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7, "eight" to 8,
        "nine" to 9, "ten" to 10, "fifteen" to 15, "twenty" to 20, "thirty" to 30, "forty" to 40, "forty five" to 45,
        "sixty" to 60, "ninety" to 90,
    )

    private val SHELF_REMOVE = Regex("(?:remove|take|delete) (?:this|it|this book) (?:from|off) (reading|read|wishlist|wish list)(?: shelf)?")
    private fun shelfFromWord(word: String): Shelf = when (word) { "reading" -> Shelf.Reading; "read" -> Shelf.Read; else -> Shelf.Wishlist }
    private val SHELF_ADD = Regex("(?:add|put|save) (?:this|it|this book)(?: (?:on|in))? (reading|read|wishlist|wish list)(?: shelf)?")
    private val SHELF_MARK_READ = Regex("mark (?:this|it|this book) as read")
    private fun shelfNamed(word: String): Shelf = when (word) { "reading" -> Shelf.Reading; "read" -> Shelf.Read; else -> Shelf.Wishlist }

    fun normalise(raw: String): String =
        raw.lowercase().replace("now playing", "what is playing").replace(Regex("[^a-z0-9. ]"), " ").replace(Regex("\\.(?!\\d)|(?<!\\d)\\."), " ").trim().split(Regex("\\s+"))
            .filter { it.isNotEmpty() && it !in FILLER }.joinToString(" ")

    private fun number(s: String): Int? = s.toIntOrNull() ?: NUMBERS[s]

    /** [raw] as a command in [lang], only when the WHOLE phrase is known, else null (English is the default, so every existing caller is as it was). */
    fun parse(raw: String, lang: VoiceLanguage = VoiceLanguage.English): VoiceCommand? = when (lang) {
        VoiceLanguage.English -> parseEnglish(raw)
        VoiceLanguage.Spanish -> parseSpanish(raw)
    }

    private fun parseEnglish(raw: String): VoiceCommand? {
        // "for" is a filler word, so "for you" is joined before normalising or it would vanish
        val t = normalise(raw.lowercase().replace(Regex("\\bfor you\\b"), "foryou"))
        // #1909: normalise drops my / the / a / to, so "take this off my wishlist" is "take this off wishlist"; "this" or "it" is required
        SHELF_REMOVE.matchEntire(t)?.let { m -> return VoiceCommand.RemoveThisFromShelf(shelfFromWord(m.groupValues[1])) }
        // #1909: normalise drops my / the / a / to, so "add this to my wishlist" is "add this wishlist" and "put this on the read shelf" is "put this on read shelf"
        SHELF_ADD.matchEntire(t)?.let { m -> return VoiceCommand.AddThisToShelf(shelfNamed(m.groupValues[1])) }
        SHELF_MARK_READ.matchEntire(t)?.let { return VoiceCommand.AddThisToShelf(Shelf.Read) }
        when (t) {
            "play", "resume", "continue", "start", "keep going", "go" -> return VoiceCommand.Play
            "pause", "stop", "hold on", "wait" -> return VoiceCommand.Pause
            "next", "next chapter", "skip", "skip chapter" -> return VoiceCommand.Next
            "previous", "previous chapter", "back", "last chapter", "go back" -> return VoiceCommand.Previous
            "faster", "speed up" -> return VoiceCommand.SpeedStep(true)
            "slower", "slow down" -> return VoiceCommand.SpeedStep(false)
            "normal speed", "regular speed" -> return VoiceCommand.SetSpeed(1f)
            "what is playing", "whats playing", "what is this", "now playing", "what am i listening" -> return VoiceCommand.NowPlaying
            "briefing", "play briefing", "morning briefing", "play morning briefing" -> return VoiceCommand.PlayBriefing
            "feed", "play feed", "foryou", "play foryou" -> return VoiceCommand.PlayFeed
            "stop briefing", "end briefing", "stop feed", "end feed" -> return VoiceCommand.StopBriefing
            "sleep at end of chapter", "sleep end of chapter", "sleep after this chapter" -> return VoiceCommand.SleepEndOfChapter
            "cancel sleep", "cancel timer", "no sleep timer", "stop sleep timer" -> return VoiceCommand.CancelSleep
            "help", "what can i say" -> return VoiceCommand.Help
            "read last note", "read latest note", "play last note", "play latest note" -> return VoiceCommand.ReadLastNote
            // #1909: normalise drops my / the / a / for / to and turns the apostrophe into a gap: "what's in my library" is "what s in library"
            "what s in library", "whats in library", "what is in library", "read library", "list library",
            "what books do i have", "which books do i have" -> return VoiceCommand.ReadLibrary
            // #1909: normalise drops a / my / the / to, so "add this to my library" is "add this library"
            "add library", "add this library", "add this book library", "add it library",
            "save library", "save this library", "save this book library" -> return VoiceCommand.AddThis
            // #1909: normalise drops my / the / a / to / for, so "list my sources" is "list sources"
            "what sources are on", "which sources are on", "what sources are switched on", "which sources are switched on",
            "what sources do i have", "which sources do i have", "list sources", "read sources" -> return VoiceCommand.ReadSources
            // #1909: normalise drops my / the / a, so "what's in my follows" is "what s in follows"
            "what am i following", "what do i follow", "which books do i follow", "which fictions do i follow",
            "list follows", "read follows", "what s in follows", "whats in follows" -> return VoiceCommand.ReadFollows
            // #1909: normalise drops my / the / a / on / to, so "what's on my shelves" is "what s on shelves" (and "on" is not dropped)
            "what shelves do i have", "which shelves do i have", "what shelves are there", "list shelves", "read shelves",
            "what s on shelves", "whats on shelves", "what is on shelves" -> return VoiceCommand.ReadShelves
            // #1911: normalise drops a / my / the, so "take a note" is "take note" and "save my note" is "save note"
            "take note", "make note", "start note", "new note", "record note" -> return VoiceCommand.TakeNote
            "done", "stop note", "finish note", "save note", "end note", "stop recording" -> return VoiceCommand.StopNote
            // normalise drops my / the / a / to: "continue where I left off" stays whole, "play my last book" is "play last book"
            "where i left off", "continue where i left off", "resume where i left off", "pick up where i left off", "play where i left off",
            "continue last book", "resume last book", "play last book", "continue listening" -> return VoiceCommand.ResumeLast
        }
        Regex("^(?:skip|go) (?:forward|ahead) (.+?)(?: seconds?)?$").matchEntire(t)?.let { m -> number(m.groupValues[1])?.let { return VoiceCommand.Seek(it) } }
        Regex("^(?:skip|go|rewind) (?:back|backward|backwards)(?: (.+?))?(?: seconds?)?$").matchEntire(t)?.let { m ->
            val n = if (m.groupValues[1].isEmpty()) 30 else number(m.groupValues[1]) ?: return null
            return VoiceCommand.Seek(-n)
        }
        Regex("^sleep(?: timer)?(?: in| for)? ([a-z0-9]+(?: [a-z]+)??)(?: minutes?)?$").matchEntire(t)?.let { m ->
            number(m.groupValues[1])?.takeIf { it in 1..180 }?.let { return VoiceCommand.SleepIn(it) }
        }
        Regex("^(?:speed|set speed) (?:to )?(.+)$").matchEntire(t)?.let { m ->
            val s = m.groupValues[1].replace(" point ", ".").toFloatOrNull()
            if (s != null && s in 0.5f..3f) return VoiceCommand.SetSpeed(s)
        }
        return null
    }

    /** The normalised title in "play|read|listen <x>", only when the phrase is not itself a known command. */
    fun titleQuery(raw: String?): String? {
        if (raw.isNullOrBlank() || parse(raw) != null) return null
        return Regex("^(?:play|read|listen) (.+)$").matchEntire(normalise(raw))?.groupValues?.get(1)?.takeIf { it.isNotEmpty() }
    }

    /** #1911: the words of "search my notes for <words>", else null. */
    fun noteQuery(raw: String?): String? {
        if (raw.isNullOrBlank() || parse(raw) != null) return null
        return Regex("^(?:search|find) notes? (?:about |on |containing )?(.+)$").matchEntire(normalise(raw))?.groupValues?.get(1)?.takeIf { it.isNotEmpty() }
    }

    fun isYes(raw: String, lang: VoiceLanguage): Boolean =
        if (lang == VoiceLanguage.English) isYes(raw) else normaliseEs(raw) in ES_YES
    fun isNo(raw: String, lang: VoiceLanguage): Boolean =
        if (lang == VoiceLanguage.English) isNo(raw) else normaliseEs(raw) in ES_NO

    // ---- Spanish (#1920 item 3): the command vocabulary only; the recogniser model stays English until a Spanish one ships ----
    private val ES_FILLER = setOf("por", "favor", "ahora", "el", "la", "mi", "hey", "candela", "oye")
    private val ES_YES = setOf("si", "claro", "vale", "adelante", "correcto", "de acuerdo", "hazlo", "confirma", "ok", "okay", "dale", "bueno", "listo")
    private val ES_NO = setOf("no", "cancela", "cancelar", "olvidalo", "no lo hagas", "deja")
    private val ES_NUMBERS: Map<String, Int> = buildMap {
        val units = listOf("un", "dos", "tres", "cuatro", "cinco", "seis", "siete", "ocho", "nueve")
        units.forEachIndexed { i, w -> put(w, i + 1) }
        put("uno", 1)
        listOf("diez", "once", "doce", "trece", "catorce", "quince", "dieciseis", "diecisiete", "dieciocho", "diecinueve")
            .forEachIndexed { i, w -> put(w, 10 + i) }
        put("veinte", 20)
        put("veintiun", 21); put("veintiuno", 21)
        listOf("veintidos", "veintitres", "veinticuatro", "veinticinco", "veintiseis", "veintisiete", "veintiocho", "veintinueve")
            .forEachIndexed { i, w -> put(w, 22 + i) }
        val tens = listOf("treinta", "cuarenta", "cincuenta", "sesenta", "setenta", "ochenta", "noventa")
        tens.forEachIndexed { i, w ->
            put(w, 30 + 10 * i)
            units.forEachIndexed { j, u -> put("$w y $u", 30 + 10 * i + j + 1) }
            put("$w y uno", 30 + 10 * i + 1)
        }
        put("cien", 100)
    }

    /** A digit string or a Spanish number word up to 100, and "ciento" plus one up to 99. */
    private fun esNumber(s: String): Int? =
        s.toIntOrNull() ?: ES_NUMBERS[s] ?: s.removePrefix("ciento ").takeIf { it != s }?.let { rest -> (rest.toIntOrNull() ?: ES_NUMBERS[rest])?.takeIf { it < 100 }?.plus(100) }

    /** Lower case, accents folded to plain letters, punctuation (including ¿ and ¡) gone, filler words dropped. */
    fun normaliseEs(raw: String): String =
        java.text.Normalizer.normalize(raw.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
            .replace(Regex("[^a-z0-9. ]"), " ").replace(Regex("\\.(?!\\d)|(?<!\\d)\\."), " ").trim().split(Regex("\\s+"))
            .filter { it.isNotEmpty() && it !in ES_FILLER }.joinToString(" ")

    private fun parseSpanish(raw: String): VoiceCommand? {
        val t = normaliseEs(raw)
        when (t) {
            "reproduce", "reproducir", "continua", "continuar", "sigue", "seguir", "reanuda", "reanudar", "empieza" -> return VoiceCommand.Play
            "pausa", "pausar", "para", "detente", "espera", "alto" -> return VoiceCommand.Pause
            "siguiente", "siguiente capitulo", "proximo", "proximo capitulo", "salta", "salta capitulo" -> return VoiceCommand.Next
            "anterior", "capitulo anterior", "atras", "vuelve", "volver" -> return VoiceCommand.Previous
            "mas rapido", "acelera", "acelerar" -> return VoiceCommand.SpeedStep(true)
            "mas lento", "mas despacio", "desacelera" -> return VoiceCommand.SpeedStep(false)
            "velocidad normal" -> return VoiceCommand.SetSpeed(1f)
            "que se reproduce", "que suena", "que es esto", "que estoy escuchando" -> return VoiceCommand.NowPlaying
            "ayuda", "que puedo decir" -> return VoiceCommand.Help
            "donde lo deje", "continua donde lo deje", "sigue donde lo deje", "reanuda donde lo deje" -> return VoiceCommand.ResumeLast
            // #1909: normalise drops el / la / mi / por favor, so "agrega esto a mi biblioteca" is "agrega esto a biblioteca"
            "agrega esto a biblioteca", "anade esto a biblioteca", "agrega este libro a biblioteca", "anade este libro a biblioteca",
            "guarda esto en biblioteca", "guarda este libro en biblioteca", "agregalo a biblioteca", "anadelo a biblioteca" -> return VoiceCommand.AddThis
            "que hay en biblioteca", "que tengo en biblioteca", "que libros tengo", "lee biblioteca", "lista biblioteca" -> return VoiceCommand.ReadLibrary
            "que fuentes estan activas", "que fuentes estan activadas", "que fuentes estan encendidas", "que fuentes tengo",
            "que fuentes hay", "lista mis fuentes", "lee mis fuentes" -> return VoiceCommand.ReadSources
        }
        Regex("^(?:adelanta|avanza) (.+?)(?: segundos?)?$").matchEntire(t)?.let { m -> esNumber(m.groupValues[1])?.let { return VoiceCommand.Seek(it) } }
        Regex("^(?:retrocede|rebobina|atrasa)(?: (.+?))?(?: segundos?)?$").matchEntire(t)?.let { m ->
            val n = if (m.groupValues[1].isEmpty()) 30 else esNumber(m.groupValues[1]) ?: return null
            return VoiceCommand.Seek(-n)
        }
        Regex("^(?:duermete|apagate)(?: en)? (.+?)(?: minutos?)?$").matchEntire(t)?.let { m ->
            esNumber(m.groupValues[1])?.takeIf { it in 1..180 }?.let { return VoiceCommand.SleepIn(it) }
        }
        return null
    }
    fun isYes(raw: String): Boolean = normalise(raw) in setOf("yes", "yeah", "yep", "do it", "confirm", "sure", "go ahead", "correct")
    fun isNo(raw: String): Boolean = normalise(raw) in setOf("no", "nope", "cancel", "never mind", "dont", "dont do it", "stop that")
}

object VoiceDialogue {
    const val HELP = "You can say play, pause, next, back, skip back thirty seconds, faster, slower, sleep in twenty minutes, " +
        "what is playing, or play my briefing."
    const val DIDNT_UNDERSTAND = "Sorry, I did not catch that. Say help to hear what you can say."
    const val CANCELLED = "Okay, cancelled."
    const val FAILED = "Sorry, that did not work."
    const val NOTHING_TO_ADD = "Nothing is playing to add."
    const val NOTHING_TO_REMOVE = "Nothing is playing to remove."
    /** The speech model is not on the phone, so nothing could be heard (JP's 1.17.3 test, 12-12: "it didn't hear anything"). */
    const val NO_MODEL = "I can't hear you yet: my speech model is not on this phone. I'm downloading it now, and I'll say when it's ready."
    const val MODEL_READY = "I can hear you now. To ask me something, tap the Talk to Candela tile, or double-press while nothing is playing."
    const val MODEL_FAILED = "The speech model did not download. Check the connection, then try again: tap the Talk to Candela tile, or double-press while nothing is playing."

    /** Turn one heard phrase into a reply. A null [heard] is silence. */
    fun hear(heard: String?, facts: VoicePlayerFacts): VoiceTurn {
        if (heard.isNullOrBlank()) return VoiceTurn.Say("I did not hear anything.")
        val parsed = VoiceCommandParser.parse(heard) ?: return VoiceTurn.Say(DIDNT_UNDERSTAND)
        // with nothing loaded, "play", "resume" and "continue" mean the last-played book (there is no loaded book to play)
        val cmd = if (parsed == VoiceCommand.Play && facts.fictionTitle.isNullOrBlank()) VoiceCommand.ResumeLast else parsed
        return when (cmd) {
            VoiceCommand.NowPlaying -> VoiceTurn.Say(nowPlaying(facts))
            VoiceCommand.Help -> VoiceTurn.Say(HELP)
            VoiceCommand.AddThis -> {
                val id = facts.fictionId?.trim().orEmpty()
                if (id.isEmpty()) VoiceTurn.Say(NOTHING_TO_ADD)
                else VoiceCommand.AddToLibrary(id, facts.fictionTitle?.takeIf { it.isNotBlank() } ?: "this book").let { VoiceTurn.Confirm(repeatBack(it), it) }
            }
            is VoiceCommand.RemoveThisFromShelf -> {
                val id = facts.fictionId?.trim().orEmpty()
                if (id.isEmpty()) VoiceTurn.Say(NOTHING_TO_REMOVE)
                else VoiceCommand.RemoveFromShelf(id, facts.fictionTitle?.takeIf { it.isNotBlank() } ?: "this book", cmd.shelf).let { VoiceTurn.Confirm(repeatBack(it), it) }
            }
            is VoiceCommand.AddThisToShelf -> {
                val id = facts.fictionId?.trim().orEmpty()
                if (id.isEmpty()) VoiceTurn.Say(NOTHING_TO_ADD)
                else VoiceCommand.AddToShelf(id, facts.fictionTitle?.takeIf { it.isNotBlank() } ?: "this book", cmd.shelf).let { VoiceTurn.Confirm(repeatBack(it), it) }
            }
            VoiceCommand.TakeNote, VoiceCommand.StopNote -> VoiceTurn.Say(NOTE_VIA_LOOP_ONLY)
            else -> VoiceTurn.Confirm(repeatBack(cmd), cmd)
        }
    }

    /** What is said when [c] could not be done (perform returned false): an empty feed has its own line. */
    fun failed(c: VoiceCommand): String = when (c) {
        VoiceCommand.PlayFeed -> "Your feed is empty."
        is VoiceCommand.PlayTitle -> "Sorry, I could not play ${c.title}."
        is VoiceCommand.AddToLibrary -> "I could not add ${c.title.take(MAX_TITLE_CHARS).trimEnd()} to your library."
        is VoiceCommand.RemoveFromShelf -> "I could not take ${c.title.take(MAX_TITLE_CHARS).trimEnd()} off your ${c.shelf.displayName} shelf."
        is VoiceCommand.AddToShelf -> "I could not put ${c.title.take(MAX_TITLE_CHARS).trimEnd()} on your ${c.shelf.displayName} shelf."
        VoiceCommand.ResumeLast -> "I could not find anything to continue."
        else -> FAILED
    }
    /** Slice 3: the reply to "play <query>" given the library's books. */
    fun titleTurn(query: String, books: List<VoiceBook>): VoiceTurn = when (val c = VoiceTitles.choose(query, books)) {
        TitleChoice.None -> VoiceTurn.Say("I could not find $query in your library.")
        is TitleChoice.One -> VoiceCommand.PlayTitle(c.book.id, c.book.title).let { VoiceTurn.Confirm(repeatBack(it), it) }
        is TitleChoice.Many -> {
            val names = c.books.map { it.title }
            val list = if (names.size <= 3) {
                if (names.size == 2) "${names[0]} and ${names[1]}" else names.dropLast(1).joinToString(", ") + " and " + names.last()
            } else names.take(3).joinToString(", ") + " and ${names.size - 3} more"
            VoiceTurn.Say("I found ${names.size} books: $list. Say the full title.")
        }
    }

    private const val NOTE_MAX_CHARS = 400

    /** #1909: the spoken answer to "what is in my library". */
    fun libraryTurn(books: List<VoiceBook>): VoiceTurn {
        if (books.isEmpty()) return VoiceTurn.Say("Your library is empty.")
        val names = books.map { it.title.trim().take(MAX_TITLE_CHARS).trimEnd().ifEmpty { "an untitled book" } }
        val list = when {
            names.size == 1 -> names[0]
            names.size == 2 -> "${names[0]} and ${names[1]}"
            names.size == 3 -> names.dropLast(1).joinToString(", ") + " and " + names.last()
            else -> names.take(3).joinToString(", ") + " and ${names.size - 3} more"
        }
        return VoiceTurn.Say("You have ${names.size} ${if (names.size == 1) "book" else "books"}: $list.")
    }
    /** #1909: the spoken answer to "what am I following". */
    fun followsTurn(books: List<VoiceBook>): VoiceTurn {
        if (books.isEmpty()) return VoiceTurn.Say("You are not following anything.")
        val names = books.map { it.title.trim().take(MAX_TITLE_CHARS).trimEnd().ifEmpty { "an untitled book" } }
        val list = when {
            names.size == 1 -> names[0]
            names.size == 2 -> "${names[0]} and ${names[1]}"
            names.size == 3 -> names.dropLast(1).joinToString(", ") + " and " + names.last()
            else -> names.take(3).joinToString(", ") + " and ${names.size - 3} more"
        }
        return VoiceTurn.Say("You follow ${names.size} ${if (names.size == 1) "book" else "books"}: $list.")
    }
    /** #1909: the spoken answer to "what shelves do I have". */
    fun shelvesTurn(shelves: List<VoiceShelf>): VoiceTurn {
        if (shelves.isEmpty()) return VoiceTurn.Say("You have no shelves.")
        val parts = shelves.map { s ->
            val name = s.name.trim().take(MAX_TITLE_CHARS).trimEnd().ifEmpty { "an unnamed shelf" }
            "$name, " + when (s.count) { 0 -> "no books"; 1 -> "1 book"; else -> "${s.count} books" }
        }
        val list = if (parts.size <= 4) parts.joinToString("; ") else parts.take(4).joinToString("; ") + " and ${parts.size - 4} more"
        return VoiceTurn.Say("Your shelves: $list.")
    }
    /** #1909: the spoken answer to "what sources are on". */
    fun sourcesTurn(names: List<String>): VoiceTurn {
        if (names.isEmpty()) return VoiceTurn.Say("No sources are switched on.")
        val shown = names.map { it.trim().take(MAX_TITLE_CHARS).trimEnd().ifEmpty { "an unnamed source" } }
        val list = when {
            shown.size == 1 -> shown[0]
            shown.size == 2 -> "${shown[0]} and ${shown[1]}"
            shown.size == 3 -> shown.dropLast(1).joinToString(", ") + " and " + shown.last()
            else -> shown.take(3).joinToString(", ") + " and ${shown.size - 3} more"
        }
        return VoiceTurn.Say("${shown.size} ${if (shown.size == 1) "source is" else "sources are"} on: $list.")
    }

    /** Slice 5: the spoken answer to "read my last note"; a question, so never confirmed. */
    fun noteTurn(note: VoiceNote?): VoiceTurn {
        if (note == null) return VoiceTurn.Say("You have no notes yet.")
        val text = note.text?.trim()?.replace(Regex("\\s+"), " ")?.takeIf { it.isNotEmpty() }
        if (text == null) {
            return VoiceTurn.Say(if (note.transcribing) "Your last note is still being transcribed." else "Your last note has no text.")
        }
        val title = note.title.trim()
        val lead = if (title.isEmpty()) "Your last note: " else "Your last note, $title: "
        if (text.length <= NOTE_MAX_CHARS) return VoiceTurn.Say(lead + text)
        val cut = text.lastIndexOf(' ', NOTE_MAX_CHARS).takeIf { it > NOTE_MAX_CHARS / 2 } ?: NOTE_MAX_CHARS
        return VoiceTurn.Say(lead + text.substring(0, cut).trimEnd(' ', ',', ';', ':', '.', '-') + ". That is the start of it.")
    }

    /** #1911: said only after the recorder took the start. */
    const val NOTE_RECORDING = "Recording your note. Wake me and say done to save it."
    const val NOTE_NOT_STARTED = "I could not start a note."
    const val NOTE_SAVED = "Note saved."
    const val NOTE_NONE_ACTIVE = "No note is being recorded."
    const val NOTE_SAVE_FAILED = "I could not save that note."
    const val NOTE_CAP_SAVED = "Your last note reached its time limit and was saved."
    const val NOTE_CAP_FAILED = "Your last note reached its time limit but could not be saved."

    /** The line for a take that stopped itself at its time limit. */
    fun capNoticeLine(n: NoteCapNotice): String = if (n == NoteCapNotice.Saved) NOTE_CAP_SAVED else NOTE_CAP_FAILED
    /** What [hear] answers to a note command: only the loop, through a [NoteRecorder], may start or stop a recording. */
    const val NOTE_VIA_LOOP_ONLY = "I cannot take notes from here."
    fun noFacts() = VoicePlayerFacts()

    /** #1911: the one-sentence answer to a note search; the newest match is read, a long one cut like "read my last note". */
    fun noteSearchAnswer(query: String, notes: List<VoiceNote>): String {
        if (notes.isEmpty()) return "I found no notes about $query."
        val first = notes.first()
        val text = first.text?.trim()?.replace(Regex("\\s+"), " ")?.takeIf { it.isNotEmpty() } ?: return "That note has no text yet."
        val title = first.title.trim()
        val lead = if (notes.size == 1) (if (title.isEmpty()) "Your note: " else "Your note, $title: ")
            else "I found ${notes.size} notes. The newest" + (if (title.isEmpty()) ": " else ", $title: ")
        if (text.length <= NOTE_MAX_CHARS) return lead + text
        val cut = text.lastIndexOf(' ', NOTE_MAX_CHARS).takeIf { it > NOTE_MAX_CHARS / 2 } ?: NOTE_MAX_CHARS
        return lead + text.substring(0, cut).trimEnd(' ', ',', ';', ':', '.', '-') + ". That is the start of it."
    }

    /** The answer to a repeat-back. */
    fun confirm(heard: String?, pending: VoiceCommand): VoiceTurn = when {
        heard != null && VoiceCommandParser.isYes(heard) -> VoiceTurn.Do(pending, done(pending))
        else -> VoiceTurn.Say(CANCELLED)
    }

    fun nowPlaying(f: VoicePlayerFacts): String = when {
        f.fictionTitle.isNullOrBlank() -> "Nothing is playing."
        f.chapterTitle.isNullOrBlank() -> "${if (f.isPlaying) "Playing" else "Paused on"} ${f.fictionTitle}."
        else -> "${if (f.isPlaying) "Playing" else "Paused on"} ${f.fictionTitle}, ${f.chapterTitle}."
    }

    fun repeatBack(c: VoiceCommand): String = when (c) {
        VoiceCommand.Play -> "Play. Say yes."
        VoiceCommand.Pause -> "Pause. Say yes."
        VoiceCommand.Next -> "Next chapter. Say yes."
        VoiceCommand.Previous -> "Previous chapter. Say yes."
        is VoiceCommand.Seek -> if (c.seconds < 0) "Back ${-c.seconds} seconds. Say yes." else "Forward ${c.seconds} seconds. Say yes."
        is VoiceCommand.SetSpeed -> "Speed ${fmt(c.speed)}. Say yes."
        is VoiceCommand.SpeedStep -> if (c.faster) "Faster. Say yes." else "Slower. Say yes."
        is VoiceCommand.SleepIn -> "Sleep in ${c.minutes} minutes. Say yes."
        VoiceCommand.SleepEndOfChapter -> "Sleep at the end of this chapter. Say yes."
        VoiceCommand.CancelSleep -> "Cancel the sleep timer. Say yes."
        VoiceCommand.PlayBriefing -> "Play your briefing. Say yes."
        VoiceCommand.StopBriefing -> "Stop the briefing. Say yes."
        VoiceCommand.PlayFeed -> "Play your feed. Say yes."
        is VoiceCommand.PlayTitle -> "Play ${c.title}. Say yes."
        is VoiceCommand.AddToLibrary -> "Add ${c.title.take(MAX_TITLE_CHARS).trimEnd()} to your library. Say yes."
        VoiceCommand.AddThis -> error("AddThis is turned into AddToLibrary by hear")
        is VoiceCommand.RemoveThisFromShelf -> error("RemoveThisFromShelf is turned into RemoveFromShelf by hear")
        is VoiceCommand.RemoveFromShelf -> "Take ${c.title.take(MAX_TITLE_CHARS).trimEnd()} off your ${c.shelf.displayName} shelf. Say yes."
        is VoiceCommand.AddThisToShelf -> error("AddThisToShelf is turned into AddToShelf by hear")
        is VoiceCommand.AddToShelf -> "Put ${c.title.take(MAX_TITLE_CHARS).trimEnd()} on your ${c.shelf.displayName} shelf. Say yes."
        VoiceCommand.ResumeLast -> "Continue where you left off. Say yes."
        VoiceCommand.NowPlaying, VoiceCommand.Help, VoiceCommand.ReadLastNote, VoiceCommand.ReadLibrary, VoiceCommand.ReadSources, VoiceCommand.ReadShelves, VoiceCommand.ReadFollows, VoiceCommand.TakeNote, VoiceCommand.StopNote -> error("a question is never confirmed")
    }

    /** The resume repeat-back, naming the book when its title is known so a stale record is caught before the yes. */
    fun resumeRepeatBack(title: String?): String =
        if (title.isNullOrBlank()) repeatBack(VoiceCommand.ResumeLast)
        else "Continue ${title.trim().take(MAX_TITLE_CHARS).trimEnd()} where you left off. Say yes."

    /** A title comes from outside sources: never speak more than this many characters of one. */
    const val MAX_TITLE_CHARS = 80

    fun done(c: VoiceCommand): String = when (c) {
        VoiceCommand.Play -> "Playing."
        VoiceCommand.Pause -> "Paused."
        VoiceCommand.Next -> "Next chapter."
        VoiceCommand.Previous -> "Previous chapter."
        is VoiceCommand.Seek -> if (c.seconds < 0) "Back ${-c.seconds} seconds." else "Forward ${c.seconds} seconds."
        is VoiceCommand.SetSpeed -> "Speed ${fmt(c.speed)}."
        is VoiceCommand.SpeedStep -> if (c.faster) "Faster." else "Slower."
        is VoiceCommand.SleepIn -> "Sleeping in ${c.minutes} minutes."
        VoiceCommand.SleepEndOfChapter -> "Sleeping at the end of the chapter."
        VoiceCommand.CancelSleep -> "Sleep timer off."
        VoiceCommand.PlayBriefing -> "Playing your briefing."
        VoiceCommand.StopBriefing -> "Briefing stopped."
        VoiceCommand.PlayFeed -> "Playing your feed."
        is VoiceCommand.PlayTitle -> "Playing ${c.title}."
        is VoiceCommand.AddToLibrary -> "Added ${c.title.take(MAX_TITLE_CHARS).trimEnd()} to your library."
        VoiceCommand.AddThis -> ""
        is VoiceCommand.RemoveThisFromShelf -> ""
        is VoiceCommand.RemoveFromShelf -> "Took ${c.title.take(MAX_TITLE_CHARS).trimEnd()} off your ${c.shelf.displayName} shelf."
        is VoiceCommand.AddThisToShelf -> ""
        is VoiceCommand.AddToShelf -> "Put ${c.title.take(MAX_TITLE_CHARS).trimEnd()} on your ${c.shelf.displayName} shelf."
        VoiceCommand.ResumeLast -> "Continuing where you left off."
        VoiceCommand.NowPlaying, VoiceCommand.Help, VoiceCommand.ReadLastNote, VoiceCommand.ReadLibrary, VoiceCommand.ReadSources, VoiceCommand.ReadShelves, VoiceCommand.ReadFollows, VoiceCommand.TakeNote, VoiceCommand.StopNote -> ""
    }

    private fun fmt(s: Float): String = if (s == s.toInt().toFloat()) s.toInt().toString() else "%.2f".format(s).trimEnd('0')
}
