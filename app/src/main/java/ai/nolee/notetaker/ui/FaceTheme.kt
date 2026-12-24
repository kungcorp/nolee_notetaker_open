package ai.nolee.notetaker.ui

import androidx.compose.ui.graphics.Color

enum class FaceTheme(val title: String, val paper: Color, val ink: Color, val accent: Color, val detail: Color) {
    INK("Ink", Color.Black, Color(0xFFF6F4EF), Color(0xFFFC645D), Color(0xFF99C6EF)),
    PAPER("Paper", Color(0xFFF6F4EF), Color(0xFF191918), Color(0xFFDA392D), Color(0xFF335C85)),
    BLOOM("Pink Press", Color(0xFFF2A9BD), Color(0xFF25231F), Color(0xFF53433F), Color(0xFF53433F)),
    SEA("Deep sea", Color(0xFF081D32), Color(0xFFD9F3FF), Color(0xFF73EEDD), Color(0xFF82BFFF)),
    GROVE("Matcha", Color(0xFFE9F0D6), Color(0xFF203F35), Color(0xFFB0471F), Color(0xFF476929));

    // Listening has its own tint so the indicator stays distinct from the second hand.
    fun listeningGlow(inverted: Boolean) = when(this) {
        INK -> if(inverted) Color(0xFF487FB2) else Color(0xFF8BCAFF)
        PAPER -> if(inverted) Color(0xFF8BCAFF) else Color(0xFF487FB2)
        BLOOM -> if(inverted) Color(0xFFCD7095) else Color(0xFFFFF4D9)
        SEA -> if(inverted) Color(0xFF087C86) else Color(0xFF68F2DC)
        GROVE -> if(inverted) Color(0xFFC7E997) else Color(0xFF488767)
    }

    val press get() = this == BLOOM
    val alternate get() = if (press) Color(0xFFF7EFDC) else ink
    val alternateInk get() = if (press) ink else paper
}
