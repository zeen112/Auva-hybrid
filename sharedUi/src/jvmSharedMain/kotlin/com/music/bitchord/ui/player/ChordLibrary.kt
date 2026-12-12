package com.music.bitchord.ui.player

import com.music.bitchord.data.chords.ChordSegment
import kotlin.math.abs

internal enum class ChordQuality(val label: String, val aliases: List<String> = emptyList()) {
    MAJOR("", listOf("maj", "M")),
    MINOR("m", listOf("min", "-")),
    SEVEN("7", listOf("dom7")),
    MAJ7("maj7", listOf("M7", "Δ7", "delta7")),
    MIN7("m7", listOf("min7", "-7")),
    SUS2("sus2"),
    SUS4("sus4", listOf("sus")),
    DIM("dim", listOf("o", "°")),
    AUG("aug", listOf("+")),
    SIX("6"),
    MIN6("m6", listOf("min6")),
    NINE("9"),
    ADD9("add9"),
    POWER("5"),
}

internal data class ChordTone(
    val rootIndex: Int,
    val quality: ChordQuality,
    val bassIndex: Int? = null,
)

internal data class GuitarVoicing(
    val frets: List<Int>,
    val baseFret: Int = 1,
)

/** The instruments the chord sheet can draw. String ones carry their tuning. */
internal enum class ChordInstrument(
    val label: String,
    val strings: Int,
    /** Pitch class of each string, lowest string first. */
    val tuning: List<Int>,
) {
    GUITAR("Gitar", 6, listOf(4, 9, 2, 7, 11, 4)),
    UKULELE("Ukulele", 4, listOf(7, 0, 4, 9)),
    BASS("Bass", 4, listOf(4, 9, 2, 7)),
    MANDOLIN("Mandolin", 4, listOf(7, 2, 9, 4)),
    PIANO("Piano", 0, emptyList()),
    ;
}

internal object ChordLibrary {

    /** The chord's pitch classes, root included. */
    fun chordPitchClasses(tone: ChordTone): Set<Int> {
        val intervals = when (tone.quality) {
            ChordQuality.MAJOR -> intArrayOf(0, 4, 7)
            ChordQuality.MINOR -> intArrayOf(0, 3, 7)
            ChordQuality.SEVEN -> intArrayOf(0, 4, 7, 10)
            ChordQuality.MAJ7 -> intArrayOf(0, 4, 7, 11)
            ChordQuality.MIN7 -> intArrayOf(0, 3, 7, 10)
            ChordQuality.SUS2 -> intArrayOf(0, 2, 7)
            ChordQuality.SUS4 -> intArrayOf(0, 5, 7)
            ChordQuality.DIM -> intArrayOf(0, 3, 6)
            ChordQuality.AUG -> intArrayOf(0, 4, 8)
            ChordQuality.SIX -> intArrayOf(0, 4, 7, 9)
            ChordQuality.MIN6 -> intArrayOf(0, 3, 7, 9)
            ChordQuality.NINE -> intArrayOf(0, 4, 7, 10, 2)
            ChordQuality.ADD9 -> intArrayOf(0, 4, 7, 2)
            ChordQuality.POWER -> intArrayOf(0, 7)
        }
        return intervals.map { ((tone.rootIndex + it) % 12 + 12) % 12 }.toSet()
    }

    /**
     * A playable shape for any stringed instrument, searched rather than
     * tabulated: every string's frets 0..5 that land on a chord tone are
     * tried, and the shape scored on root-in-the-bass, tones covered, span
     * and open strings. Four strings make this a few thousand candidates at
     * most, and the result is remembered by [rememberVoicing] in the UI.
     */
    fun stringVoicing(
        raw: String?,
        instrument: ChordInstrument,
        transposeSemitones: Int = 0,
        capo: Int = 0,
    ): GuitarVoicing {
        val strings = instrument.strings
        if (strings == 0) return GuitarVoicing(emptyList())
        val parsed = parse(raw) ?: return GuitarVoicing(List(strings) { -1 })
        var tone = transpose(parsed, transposeSemitones)
        if (capo > 0) tone = transpose(tone, -capo)
        val pcs = chordPitchClasses(tone)
        val tuning = instrument.tuning
        var best: List<Int>? = null
        var bestScore = Int.MIN_VALUE
        val candidates = tuning.map { open ->
            (-1..5).filter { fret -> fret < 0 || ((open + fret) % 12) in pcs }
        }
        val shape = IntArray(strings)
        fun score(frets: IntArray): Int {
            val sounded = frets.withIndex().filter { it.value >= 0 }
            if (sounded.isEmpty()) return Int.MIN_VALUE
            val pcsPlayed = sounded.map { ((tuning[it.index] + it.value) % 12) }.toSet()
            if (tone.rootIndex !in pcsPlayed) return Int.MIN_VALUE
            var s = pcsPlayed.size * 10
            if (((tuning[sounded.first().index] + sounded.first().value) % 12) == tone.rootIndex) s += 8 else s -= 4
            val positive = sounded.map { it.value }.filter { it > 0 }
            s -= (positive.maxOrNull() ?: 0) - (positive.minOrNull() ?: 0)
            s += sounded.count { it.value == 0 }
            return s
        }
        fun walk(i: Int) {
            if (i == strings) {
                val s = score(shape)
                if (s > bestScore) {
                    bestScore = s
                    best = shape.toList()
                }
                return
            }
            for (fret in candidates[i]) {
                shape[i] = fret
                walk(i + 1)
            }
        }
        walk(0)
        val frets = best ?: List(strings) { -1 }
        val positive = frets.filter { it > 0 }
        val base = if ((positive.maxOrNull() ?: 0) <= 4) 1 else (positive.minOrNull() ?: 1)
        return GuitarVoicing(frets, base)
    }
    val noteNamesSharp: List<String> = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
    val noteNamesFlat: List<String> = listOf("C", "Db", "D", "Eb", "E", "F", "Gb", "G", "Ab", "A", "Bb", "B")

    private val noteToIndex: Map<String, Int> = buildMap {
        noteNamesSharp.forEachIndexed { i, n -> put(n, i); put(n.uppercase(), i) }
        noteNamesFlat.forEachIndexed { i, n -> put(n, i); put(n.uppercase(), i) }
        put("B#", 0); put("E#", 5); put("CB", 11); put("FB", 4)
    }

    fun noteIndex(name: String): Int? = noteToIndex[name.trim()] ?: noteToIndex[name.trim().uppercase()]

    fun noteName(index: Int, preferFlat: Boolean = false): String {
        val i = ((index % 12) + 12) % 12
        return if (preferFlat) noteNamesFlat[i] else noteNamesSharp[i]
    }

    fun parse(raw: String?): ChordTone? {
        val s = raw?.trim()?.replace("♯", "#")?.replace("♭", "b") ?: return null
        if (s.isEmpty() || s == "N.C." || s == "NC" || s == "-") return null
        val slash = s.split("/", limit = 2)
        val main = slash[0]
        val bass = slash.getOrNull(1)?.let { noteIndex(it) }
        val match = Regex("^([A-Ga-g])([#b]?)(.*)$").matchEntire(main) ?: return null
        val root = noteIndex(match.groupValues[1].uppercase() + match.groupValues[2]) ?: return null
        val qRaw = match.groupValues[3].trim()
        val quality = normalizeQuality(qRaw) ?: return null
        return ChordTone(root, quality, bass)
    }

    private fun normalizeQuality(raw: String): ChordQuality? {
        val q = raw.trim()
        if (q.isEmpty()) return ChordQuality.MAJOR
        if (q == "m" || q == "min" || q == "-") return ChordQuality.MINOR
        if (q == "maj7" || q == "M7" || q == "Δ7" || q == "Maj7") return ChordQuality.MAJ7
        if (q == "m7" || q == "min7" || q == "-7") return ChordQuality.MIN7
        if (q == "7") return ChordQuality.SEVEN
        if (q == "sus2") return ChordQuality.SUS2
        if (q == "sus4" || q == "sus") return ChordQuality.SUS4
        if (q == "dim" || q == "dim7" || q == "°" || q == "o") return ChordQuality.DIM
        if (q == "aug" || q == "+") return ChordQuality.AUG
        if (q == "6") return ChordQuality.SIX
        if (q == "m6" || q == "min6") return ChordQuality.MIN6
        if (q == "9") return ChordQuality.NINE
        if (q == "add9") return ChordQuality.ADD9
        if (q == "5") return ChordQuality.POWER
        // common extended forms fallback
        if (q.startsWith("m7")) return ChordQuality.MIN7
        if (q.startsWith("maj")) return ChordQuality.MAJ7
        if (q.startsWith("m")) return ChordQuality.MINOR
        if (q.startsWith("dim")) return ChordQuality.DIM
        if (q.startsWith("aug")) return ChordQuality.AUG
        if (q.startsWith("sus2")) return ChordQuality.SUS2
        if (q.startsWith("sus4")) return ChordQuality.SUS4
        if (q.contains("9")) return if (q.startsWith("m")) ChordQuality.MIN7 else ChordQuality.NINE
        if (q.contains("7")) return if (q.startsWith("m")) ChordQuality.MIN7 else ChordQuality.SEVEN
        return ChordQuality.MAJOR
    }

    fun transpose(tone: ChordTone, semitones: Int): ChordTone {
        val step = ((semitones % 12) + 12) % 12
        if (step == 0) return tone
        return tone.copy(
            rootIndex = (tone.rootIndex + step) % 12,
            bassIndex = tone.bassIndex?.let { (it + step) % 12 },
        )
    }

    fun displayName(tone: ChordTone, preferFlat: Boolean = false): String {
        val base = noteName(tone.rootIndex, preferFlat) + tone.quality.label
        val bass = tone.bassIndex ?: return base
        return base + "/" + noteName(bass, preferFlat)
    }

    fun simplify(tone: ChordTone): ChordTone {
        val simpleQuality = when (tone.quality) {
            ChordQuality.MAJOR, ChordQuality.MINOR, ChordQuality.SUS2, ChordQuality.SUS4, ChordQuality.POWER -> tone.quality
            ChordQuality.SEVEN, ChordQuality.MAJ7, ChordQuality.SIX, ChordQuality.NINE, ChordQuality.ADD9, ChordQuality.AUG -> ChordQuality.MAJOR
            ChordQuality.MIN7, ChordQuality.MIN6 -> ChordQuality.MINOR
            ChordQuality.DIM -> ChordQuality.MINOR
        }
        return tone.copy(quality = simpleQuality, bassIndex = null)
    }

    fun isEasyOpen(tone: ChordTone): Boolean {
        if (tone.bassIndex != null) return false
        return openShape(tone.rootIndex, tone.quality) != null
    }

    fun voicing(raw: String?, transposeSemitones: Int = 0, capo: Int = 0, simplify: Boolean = false): GuitarVoicing {
        val parsed = parse(raw) ?: return GuitarVoicing(listOf(-1, -1, -1, -1, -1, -1))
        val preferFlat = preferFlatForKey(parsed.rootIndex, transposeSemitones)
        var tone = transpose(parsed, transposeSemitones)
        if (simplify) tone = simplify(tone)
        val shapeTone = if (capo > 0) transpose(tone, -capo) else tone
        val shape = shapeFor(shapeTone)
        return GuitarVoicing(shape, baseFret = baseFret(shape))
    }

    fun transformedName(raw: String?, transposeSemitones: Int = 0, simplify: Boolean = false): String? {
        val parsed = parse(raw) ?: return raw?.takeIf { it.isNotBlank() }
        val preferFlat = preferFlatForKey(parsed.rootIndex, transposeSemitones)
        var tone = transpose(parsed, transposeSemitones)
        if (simplify) tone = simplify(tone)
        return displayName(tone, preferFlat)
    }

    fun preferFlatForKey(rootIndex: Int, transposeSemitones: Int): Boolean {
        val key = ((rootIndex + transposeSemitones) % 12 + 12) % 12
        return key in setOf(1, 3, 5, 8, 10)
    }

    private fun baseFret(frets: List<Int>): Int {
        val positive = frets.filter { it > 0 }
        val min = positive.minOrNull() ?: return 1
        val max = positive.maxOrNull() ?: 1
        return if (max <= 4) 1 else min
    }

    private fun shapeFor(tone: ChordTone): List<Int> {
        openShape(tone.rootIndex, tone.quality)?.let { open ->
            val withBass = applyBass(open, tone.bassIndex)
            if (withBass != null) return withBass
        }
        val movable = movableShape(tone.rootIndex, tone.quality)
        val withBass = applyBass(movable, tone.bassIndex) ?: movable
        return withBass
    }

    private fun applyBass(shape: List<Int>, bassIndex: Int?): List<Int>? {
        if (bassIndex == null) return shape
        val strings = listOf(4, 9, 2, 7, 11, 4) // E A D G B e
        val result = shape.toMutableList()
        // find a string that can play bass note near existing shape
        val windowMin = shape.filter { it > 0 }.minOrNull() ?: 0
        val windowMax = shape.filter { it > 0 }.maxOrNull() ?: 4
        for (s in 0..5) {
            val open = strings[s]
            val fret = ((bassIndex - open) % 12 + 12) % 12
            val candidates = listOf(fret, fret + 12).filter { it == 0 || (it in (windowMin - 1).coerceAtLeast(0)..(windowMax + 2)) }
            val chosen = candidates.minByOrNull { if (it == 0) 0 else abs(it - (windowMin.coerceAtLeast(1))) }
            if (chosen != null) {
                // mute lower strings than bass
                for (k in 0 until s) result[k] = -1
                // if bass string was muted or different, set it
                result[s] = chosen
                // ensure other strings are not below bass in impossible way; keep as-is
                return result
            }
        }
        return shape
    }

    private fun openShape(root: Int, quality: ChordQuality): List<Int>? {
        val key = noteName(root) + ":" + quality.name
        return OPEN_SHAPES[key]
    }

    private val OPEN_SHAPES: Map<String, List<Int>> = buildMap {
        fun put(name: String, quality: ChordQuality, vararg frets: Int) {
            val idx = noteIndex(name) ?: return
            put(noteName(idx) + ":" + quality.name, frets.toList())
        }
        // C
        put("C", ChordQuality.MAJOR, -1, 3, 2, 0, 1, 0)
        put("C", ChordQuality.SEVEN, -1, 3, 2, 3, 1, 0)
        put("C", ChordQuality.MAJ7, -1, 3, 2, 0, 0, 0)
        put("C", ChordQuality.SIX, -1, 3, 2, 2, 1, 0)
        put("C", ChordQuality.ADD9, -1, 3, 2, 0, 3, 0)
        put("C", ChordQuality.SUS2, -1, 3, 0, 0, 1, 0)
        put("C", ChordQuality.SUS4, -1, 3, 3, 0, 1, 1)
        put("C", ChordQuality.NINE, -1, 3, 2, 3, 3, 3)
        // D
        put("D", ChordQuality.MAJOR, -1, -1, 0, 2, 3, 2)
        put("D", ChordQuality.MINOR, -1, -1, 0, 2, 3, 1)
        put("D", ChordQuality.SEVEN, -1, -1, 0, 2, 1, 2)
        put("D", ChordQuality.MAJ7, -1, -1, 0, 2, 2, 2)
        put("D", ChordQuality.MIN7, -1, -1, 0, 2, 1, 1)
        put("D", ChordQuality.SUS2, -1, -1, 0, 2, 3, 0)
        put("D", ChordQuality.SUS4, -1, -1, 0, 2, 3, 3)
        put("D", ChordQuality.SIX, -1, -1, 0, 2, 0, 2)
        put("D", ChordQuality.MIN6, -1, -1, 0, 2, 0, 1)
        put("D", ChordQuality.ADD9, -1, -1, 0, 2, 3, 0)
        put("D", ChordQuality.NINE, -1, -1, 0, 2, 1, 0)
        put("D", ChordQuality.AUG, -1, -1, 0, 3, 3, 2)
        put("D", ChordQuality.DIM, -1, -1, 0, 1, 3, 1)
        // E
        put("E", ChordQuality.MAJOR, 0, 2, 2, 1, 0, 0)
        put("E", ChordQuality.MINOR, 0, 2, 2, 0, 0, 0)
        put("E", ChordQuality.SEVEN, 0, 2, 0, 1, 0, 0)
        put("E", ChordQuality.MAJ7, 0, 2, 1, 1, 0, 0)
        put("E", ChordQuality.MIN7, 0, 2, 0, 0, 0, 0)
        put("E", ChordQuality.SUS2, 0, 2, 4, 4, 0, 0)
        put("E", ChordQuality.SUS4, 0, 2, 2, 2, 0, 0)
        put("E", ChordQuality.SIX, 0, 2, 2, 1, 2, 0)
        put("E", ChordQuality.MIN6, 0, 2, 2, 0, 2, 0)
        put("E", ChordQuality.ADD9, 0, 2, 2, 1, 0, 2)
        put("E", ChordQuality.NINE, 0, 2, 0, 1, 0, 2)
        put("E", ChordQuality.AUG, 0, 3, 2, 1, 1, 0)
        put("E", ChordQuality.DIM, 0, 1, 2, 0, -1, -1)
        put("E", ChordQuality.POWER, 0, 2, 2, -1, -1, -1)
        // F (easy partial)
        put("F", ChordQuality.MAJ7, -1, -1, 3, 2, 1, 0)
        // G
        put("G", ChordQuality.MAJOR, 3, 2, 0, 0, 0, 3)
        put("G", ChordQuality.SEVEN, 3, 2, 0, 0, 0, 1)
        put("G", ChordQuality.MAJ7, 3, 2, 0, 0, 0, 2)
        put("G", ChordQuality.MIN7, 3, 5, 3, 3, 3, 3)
        put("G", ChordQuality.SIX, 3, 2, 0, 0, 0, 0)
        put("G", ChordQuality.SUS2, 3, 0, 0, 0, 3, 3)
        put("G", ChordQuality.SUS4, 3, 3, 0, 0, 1, 3)
        put("G", ChordQuality.ADD9, 3, 0, 0, 2, 0, 3)
        put("G", ChordQuality.NINE, 3, 2, 0, 2, 0, 1)
        // A
        put("A", ChordQuality.MAJOR, -1, 0, 2, 2, 2, 0)
        put("A", ChordQuality.MINOR, -1, 0, 2, 2, 1, 0)
        put("A", ChordQuality.SEVEN, -1, 0, 2, 0, 2, 0)
        put("A", ChordQuality.MAJ7, -1, 0, 2, 1, 2, 0)
        put("A", ChordQuality.MIN7, -1, 0, 2, 0, 1, 0)
        put("A", ChordQuality.SUS2, -1, 0, 2, 2, 0, 0)
        put("A", ChordQuality.SUS4, -1, 0, 2, 2, 3, 0)
        put("A", ChordQuality.SIX, -1, 0, 2, 2, 2, 2)
        put("A", ChordQuality.MIN6, -1, 0, 2, 2, 1, 2)
        put("A", ChordQuality.ADD9, -1, 0, 2, 2, 0, 0)
        put("A", ChordQuality.NINE, -1, 0, 2, 4, 2, 3)
        put("A", ChordQuality.AUG, -1, 0, 3, 2, 2, 1)
        put("A", ChordQuality.DIM, -1, 0, 1, 2, 1, -1)
        put("A", ChordQuality.POWER, -1, 0, 2, 2, -1, -1)
        // B
        put("B", ChordQuality.SEVEN, -1, 2, 1, 2, 0, 2)
        put("B", ChordQuality.SUS2, -1, 2, 4, 4, 2, 2)
        put("B", ChordQuality.POWER, -1, 2, 4, 4, -1, -1)
        // C# / Db
        put("C#", ChordQuality.POWER, -1, 4, 6, 6, -1, -1)
        // D#/Eb
        put("D#", ChordQuality.POWER, -1, 6, 8, 8, -1, -1)
        // F#
        put("F#", ChordQuality.MINOR, 2, 4, 4, 2, 2, 2)
        put("F#", ChordQuality.POWER, 2, 4, 4, -1, -1, -1)
        // Bb
        put("A#", ChordQuality.MAJOR, -1, 1, 3, 3, 3, 1)
        put("A#", ChordQuality.POWER, -1, 1, 3, 3, -1, -1)
    }

    private fun movableShape(root: Int, quality: ChordQuality): List<Int> {
        val eRoot = 4  // E string open
        val aRoot = 9  // A string open
        val eFret = ((root - eRoot) % 12 + 12) % 12
        val aFret = ((root - aRoot) % 12 + 12) % 12
        val useE = eFret <= aFret || (eFret <= 5 && aFret == 0)
        return if (useE) eShape(eFret.coerceAtLeast(1), quality) else aShape(aFret.coerceAtLeast(1), quality)
    }

    private fun eShape(r: Int, q: ChordQuality): List<Int> = when (q) {
        ChordQuality.MAJOR -> listOf(r, r + 2, r + 2, r + 1, r, r)
        ChordQuality.MINOR -> listOf(r, r + 2, r + 2, r, r, r)
        ChordQuality.SEVEN -> listOf(r, r + 2, r, r + 1, r, r)
        ChordQuality.MAJ7 -> listOf(r, r + 2, r + 1, r + 1, r, r)
        ChordQuality.MIN7 -> listOf(r, r + 2, r, r, r, r)
        ChordQuality.SUS2 -> listOf(r, r + 2, r + 2, r, r, r - 2).fix(r)
        ChordQuality.SUS4 -> listOf(r, r + 2, r + 2, r + 2, r, r)
        ChordQuality.DIM -> listOf(r, r + 1, r + 2, r, -1, -1)
        ChordQuality.AUG -> listOf(r, r + 3, r + 2, r + 1, r + 1, r)
        ChordQuality.SIX -> listOf(r, r + 2, r + 2, r + 1, r + 2, r)
        ChordQuality.MIN6 -> listOf(r, r + 2, r + 2, r, r + 2, r)
        ChordQuality.NINE -> listOf(r, r + 2, r, r + 1, r, r + 2)
        ChordQuality.ADD9 -> listOf(r, r + 2, r + 2, r + 1, r, r + 2)
        ChordQuality.POWER -> listOf(r, r + 2, r + 2, -1, -1, -1)
    }.normalize(r)

    private fun aShape(r: Int, q: ChordQuality): List<Int> = when (q) {
        ChordQuality.MAJOR -> listOf(-1, r, r + 2, r + 2, r + 2, r)
        ChordQuality.MINOR -> listOf(-1, r, r + 2, r + 2, r + 1, r)
        ChordQuality.SEVEN -> listOf(-1, r, r + 2, r, r + 2, r)
        ChordQuality.MAJ7 -> listOf(-1, r, r + 2, r + 1, r + 2, r)
        ChordQuality.MIN7 -> listOf(-1, r, r + 2, r, r + 1, r)
        ChordQuality.SUS2 -> listOf(-1, r, r + 2, r + 2, r, r)
        ChordQuality.SUS4 -> listOf(-1, r, r + 2, r + 2, r + 3, r)
        ChordQuality.DIM -> listOf(-1, r, r + 1, r + 2, r + 1, -1)
        ChordQuality.AUG -> listOf(-1, r, r + 3, r + 2, r + 2, r + 1)
        ChordQuality.SIX -> listOf(-1, r, r + 2, r + 2, r + 2, r + 2)
        ChordQuality.MIN6 -> listOf(-1, r, r + 2, r + 2, r + 1, r + 2)
        ChordQuality.NINE -> listOf(-1, r, r + 2, r, r + 2, r + 2)
        ChordQuality.ADD9 -> listOf(-1, r, r + 2, r + 2, r, r)
        ChordQuality.POWER -> listOf(-1, r, r + 2, r + 2, -1, -1)
    }.normalize(r)

    private fun List<Int>.fix(root: Int): List<Int> = map { if (it < 0) -1 else it }

    private fun List<Int>.normalize(root: Int): List<Int> = map {
        when {
            it < -1 -> -1
            it == -1 -> -1
            root <= 1 && it <= 0 -> 0
            it < 0 -> 0
            else -> it
        }
    }

    fun keyFromChords(chords: List<ChordSegment>): ChordTone? {
        val first = chords.firstOrNull()?.name?.let { parse(it) }
        if (first != null) return ChordTone(first.rootIndex, ChordQuality.MAJOR)
        return null
    }

    fun uniqueChords(chords: List<ChordSegment>, transposeSemitones: Int, capo: Int, simplify: Boolean): List<String> {
        val seen = linkedSetOf<String>()
        chords.forEach { seg ->
            val name = transformedName(seg.name, transposeSemitones, simplify) ?: return@forEach
            if (name.isNotBlank()) seen.add(name)
        }
        return seen.toList()
    }

    fun suggestCapo(chords: List<ChordSegment>, transposeSemitones: Int): Int {
        val roots = chords.mapNotNull { segment ->
            parse(segment.name)?.let { transpose(it, transposeSemitones).rootIndex }
        }.toSet()
        if (roots.isEmpty()) return 0
        var best = 0
        var bestScore = -1
        for (capo in 0..11) {
            val score = roots.sumOf { root ->
                when (((root - capo) % 12 + 12) % 12) {
                    0, 7, 4, 9 -> 2
                    2, 5, 11 -> 1
                    else -> 0
                }
            }
            if (score > bestScore) {
                bestScore = score
                best = capo
            }
        }
        return best
    }
}
