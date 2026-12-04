package com.music.bitchord.data.lyrics

/**
 * KO: whether lyrics are, by their letters, already in the language they would be
 * translated into — checked on the phone, nothing sent. A translation asked for on its
 * own (Settings' "자동 번역") skips such a song: Claude is asked whatever the language,
 * and a Korean song translated into Korean is money spent for nothing.
 *
 * Only scripts tell languages apart here: Korean (Hangul), Japanese (kana), Chinese
 * (Han without kana or Hangul). Latin-script targets are never "already there" —
 * English and Spanish share their letters — so those songs are translated as asked.
 */
object LyricsScript {
    private const val MIN_LETTERS = 20

    fun looksAlreadyIn(texts: List<String>, targetLanguageTag: String): Boolean {
        val base = targetLanguageTag.trim().substringBefore('-').substringBefore('_').lowercase()
        var letters = 0
        var hangul = 0
        var kana = 0
        var han = 0
        for (text in texts) for (c in text) {
            if (!c.isLetter()) continue
            letters++
            when (Character.UnicodeScript.of(c.code)) {
                Character.UnicodeScript.HANGUL -> hangul++
                Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> kana++
                Character.UnicodeScript.HAN -> han++
                else -> Unit
            }
        }
        // Too few letters to tell: translate, as a tap would.
        if (letters < MIN_LETTERS) return false
        return when (base) {
            // Mostly Hangul: a Korean song, English lines and all.
            "ko" -> hangul * 2 >= letters
            // Any real share of kana: Japanese, kanji and all.
            "ja" -> kana * 5 >= letters
            "zh" -> han * 2 >= letters && kana * 20 < letters && hangul * 20 < letters
            else -> false
        }
    }

    /**
     * Whether one line is, by its letters, already in the language it would be translated
     * into — a Korean line in a song that is half Japanese, say. Such a line is shown as
     * it is, with nothing under it: translating a reader's own language back into it only
     * rewords it. Only where a script tells the language apart (Korean, Japanese, Chinese,
     * Thai); a Latin line is never "already there".
     */
    fun lineIsIn(text: String, targetLanguageTag: String): Boolean {
        val base = targetLanguageTag.trim().substringBefore('-').substringBefore('_').lowercase()
        var letters = 0
        var hangul = 0
        var kana = 0
        var han = 0
        var thai = 0
        for (c in text) {
            if (!c.isLetter()) continue
            letters++
            when (Character.UnicodeScript.of(c.code)) {
                Character.UnicodeScript.HANGUL -> hangul++
                Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> kana++
                Character.UnicodeScript.HAN -> han++
                Character.UnicodeScript.THAI -> thai++
                else -> Unit
            }
        }
        if (letters == 0) return false
        return when (base) {
            // Mostly Hangul: "너는 나의 baby" is Korean; "I love you 사랑해" is not.
            "ko" -> hangul * 2 >= letters
            // Kana is what tells Japanese from Chinese; kanji count with it.
            "ja" -> kana > 0 && (kana + han) * 2 >= letters
            "zh" -> han * 2 >= letters && kana == 0 && hangul == 0
            "th" -> thai * 2 >= letters
            else -> false
        }
    }
}
