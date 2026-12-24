package com.clipforge.feature.editor

import org.junit.Assert.assertTrue
import org.junit.Test

class HindiPresetTest {
    @Test fun hindiPresetsContainDevanagariAndValidTemplateSlots() {
        assertTrue(HindiCreatorPresets.phrases.size >= 6)
        assertTrue(HindiCreatorPresets.phrases.all { it.any { c -> c.code in 0x0900..0x097F } })
        assertTrue(HindiCreatorPresets.titles.all { it.contains("{topic}") || it.contains("{number}") })
        assertTrue(HindiCreatorPresets.baseTags.all { it.startsWith("#") })
    }
}
