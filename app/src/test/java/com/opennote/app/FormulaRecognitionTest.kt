package com.opennote.app

import java.util.Locale
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class FormulaRecognitionTest {
    @Test fun sentencepieceTokensJoinIntoLatexWithoutSpecialTokens() {
        val tokenizer = JSONObject("""{"model":{"type":"Unigram","vocab":[["<pad>",0],["<s>",0],["</s>",0],["<unk>",0],
            ["▁E",-1],["=",-1],["▁m",-1],["c",-1],["^{2}",-1]]},
            "added_tokens":[{"id":0,"content":"<pad>","special":true},{"id":1,"content":"<s>","special":true},
            {"id":2,"content":"</s>","special":true},{"id":3,"content":"<unk>","special":true}]}""")
        val (pieces, special) = tokenizerPieces(tokenizer)
        assertEquals("E= mc^{2}", decodeFormulaTokens(listOf(1, 4, 5, 6, 7, 8, 2), pieces, special))
    }

    @Test fun byteLevelBpeTokensAreDecodedToo() {
        val tokenizer = JSONObject("""{"model":{"type":"BPE","vocab":{"<s>":0,"Ġx":1,"Ġ+":2,"y":3}},
            "added_tokens":[{"id":0,"content":"<s>","special":true}]}""")
        val (pieces, special) = tokenizerPieces(tokenizer)
        assertEquals("x +y", decodeFormulaTokens(listOf(0, 1, 2, 3), pieces, special))
    }

    @Test fun onlyMarkedPicturesAreFormulas() {
        val box = objectPoints(.1f, .1f, .3f, .2f)
        assertEquals("v^{2}", Ink(box, 0, 1f, InkTool.IMAGE, image = "png", text = FORMULA_PREFIX + "v^{2}").formulaLatex)
        assertNull(Ink(box, 0, 1f, InkTool.IMAGE, image = "png").formulaLatex)
        assertNull(Ink(box, 0, 1f, InkTool.TEXT, text = FORMULA_PREFIX + "x").formulaLatex)
        assertNull(Ink(box, 0, 1f, InkTool.IMAGE, text = FORMULA_PREFIX + "x", locked = true, isBackground = true).formulaLatex)
    }

    @Test fun turkishHandwritingUsesTheTurkishModelWhateverTheDeviceLanguage() {
        assertEquals("tr-TR", HandwritingToText.languages(Locale.US, "tr-TR").first())
        assertEquals("tr-TR", HandwritingToText.languages(Locale.forLanguageTag("tr-TR"), "").first())
        val bare = HandwritingToText.languages(Locale.forLanguageTag("tr"), "")
        assertTrue(bare.indexOf("tr-TR") in 0 until bare.indexOf("en-US"))
        assertEquals("en-US", HandwritingToText.languages(Locale.US, "").first())
        assertEquals("tr-TR", HandwritingToText.nextLanguage(""))
        assertEquals("", HandwritingToText.nextLanguage(HandwritingToText.LANGUAGES.last().first))
    }
}
