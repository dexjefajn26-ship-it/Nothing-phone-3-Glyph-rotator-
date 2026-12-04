package dev.glyphrotator.app.glyph

/**
 * A small pixel font for the scrolling-text GIFs: printable ASCII, up to 8 columns by 8 rows
 * per glyph, one byte per column (bit 0 is the top row).
 *
 * The glyph table comes from the legacy font data of the luma.core project (MIT license), see
 * NOTICE.
 */
object PixelFont {
    const val HEIGHT = 8
    private const val FIRST_CHAR = 0x20
    private const val LAST_CHAR = 0x7E
    private const val COLUMNS = 8

    /** Width of a space, in columns. */
    private const val SPACE_WIDTH = 3

    /** One entry per character from 0x20 to 0x7E: 8 columns as hex bytes. */
    private val GLYPHS = listOf(
        "0000000000000000", // 0x20
        "00065F5F06000000", // 0x21
        "0007070007070000", // 0x22
        "147F7F147F7F1400", // 0x23
        "242E6B6B3A120000", // 0x24
        "466630180C666200", // 0x25
        "307A4F5D377A4800", // 0x26
        "0407030000000000", // 0x27
        "001C3E6341000000", // 0x28
        "0041633E1C000000", // 0x29
        "082A3E1C1C3E2A08", // 0x2A
        "08083E3E08080000", // 0x2B
        "0080E06000000000", // 0x2C
        "0808080808080000", // 0x2D
        "0000606000000000", // 0x2E
        "6030180C06030100", // 0x2F
        "3E7F71594D7F3E00", // 0x30
        "40427F7F40400000", // 0x31
        "627359496F660000", // 0x32
        "226349497F360000", // 0x33
        "181C16537F7F5000", // 0x34
        "276745457D390000", // 0x35
        "3C7E4B4979300000", // 0x36
        "030371790F070000", // 0x37
        "367F49497F360000", // 0x38
        "064F49693F1E0000", // 0x39
        "0000666600000000", // 0x3A
        "0080E66600000000", // 0x3B
        "081C366341000000", // 0x3C
        "2424242424240000", // 0x3D
        "004163361C080000", // 0x3E
        "020351590F060000", // 0x3F
        "3E7F415D5D1F1E00", // 0x40
        "7C7E13137E7C0000", // 0x41
        "417F7F49497F3600", // 0x42
        "1C3E634141632200", // 0x43
        "417F7F41633E1C00", // 0x44
        "417F7F495D416300", // 0x45
        "417F7F491D010300", // 0x46
        "1C3E634151737200", // 0x47
        "7F7F08087F7F0000", // 0x48
        "00417F7F41000000", // 0x49
        "307040417F3F0100", // 0x4A
        "417F7F081C776300", // 0x4B
        "417F7F4140607000", // 0x4C
        "7F7F0E1C0E7F7F00", // 0x4D
        "7F7F060C187F7F00", // 0x4E
        "1C3E6341633E1C00", // 0x4F
        "417F7F49090F0600", // 0x50
        "1E3F21717F5E0000", // 0x51
        "417F7F09197F6600", // 0x52
        "266F4D5973320000", // 0x53
        "03417F7F41030000", // 0x54
        "7F7F40407F7F0000", // 0x55
        "1F3F60603F1F0000", // 0x56
        "7F7F3018307F7F00", // 0x57
        "43673C183C674300", // 0x58
        "074F78784F070000", // 0x59
        "476371594D677300", // 0x5A
        "007F7F4141000000", // 0x5B
        "0103060C18306000", // 0x5C
        "0041417F7F000000", // 0x5D
        "080C0603060C0800", // 0x5E
        "8080808080808080", // 0x5F
        "0000030704000000", // 0x60
        "207454543C784000", // 0x61
        "417F3F4848783000", // 0x62
        "387C44446C280000", // 0x63
        "307848493F7F4000", // 0x64
        "387C54545C180000", // 0x65
        "487E7F4903020000", // 0x66
        "98BCA4A4F87C0400", // 0x67
        "417F7F08047C7800", // 0x68
        "00447D7D40000000", // 0x69
        "60E08080FD7D0000", // 0x6A
        "417F7F10386C4400", // 0x6B
        "00417F7F40000000", // 0x6C
        "7C7C18381C7C7800", // 0x6D
        "7C7C04047C780000", // 0x6E
        "387C44447C380000", // 0x6F
        "84FCF8A4243C1800", // 0x70
        "183C24A4F8FC8400", // 0x71
        "447C784C041C1800", // 0x72
        "485C545474240000", // 0x73
        "00043E7F44240000", // 0x74
        "3C7C40403C7C4000", // 0x75
        "1C3C60603C1C0000", // 0x76
        "3C7C7038707C3C00", // 0x77
        "446C3810386C4400", // 0x78
        "9CBCA0A0FC7C0000", // 0x79
        "4C64745C4C640000", // 0x7A
        "08083E7741410000", // 0x7B
        "0000007777000000", // 0x7C
        "4141773E08080000", // 0x7D
        "0203010302030100", // 0x7E
    )

    private val DATA: Array<IntArray> = Array(GLYPHS.size) { index ->
        IntArray(COLUMNS) { column -> GLYPHS[index].substring(column * 2, column * 2 + 2).toInt(16) }
    }

    /**
     * The columns of a glyph with the empty columns on both sides removed, so letters sit
     * close together (an "i" is narrow, an "m" is wide). Characters the font doesn't have are
     * drawn as "?".
     */
    fun glyph(char: Char): IntArray {
        val code = if (char.code in FIRST_CHAR..LAST_CHAR) char.code else '?'.code
        if (code == FIRST_CHAR) return IntArray(SPACE_WIDTH)
        val columns = DATA[code - FIRST_CHAR]
        val first = columns.indexOfFirst { it != 0 }
        val last = columns.indexOfLast { it != 0 }
        if (first < 0) return IntArray(SPACE_WIDTH)
        return columns.copyOfRange(first, last + 1)
    }
}
