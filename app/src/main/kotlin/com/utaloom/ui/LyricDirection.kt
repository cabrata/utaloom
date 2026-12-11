package com.utaloom.ui

/** Android's dominant-letter rule keeps mixed Arabic/Hebrew lyric lines readable. */
internal fun isRtlLyric(text: String): Boolean {
    var balance = 0
    text.codePoints().forEach { code ->
        when (Character.getDirectionality(code)) {
            Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> balance++
            Character.DIRECTIONALITY_LEFT_TO_RIGHT -> balance--
        }
    }
    return balance > 0
}
