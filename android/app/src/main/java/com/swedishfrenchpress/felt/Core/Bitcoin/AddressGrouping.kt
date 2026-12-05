package com.swedishfrenchpress.felt.Core.Bitcoin

/**
 * How the Receive tab writes a whole address so it can be checked against
 * the sender's screen: groups of four characters, six groups to a line where
 * the width allows. A native SegWit address is 42 characters, so it makes
 * eleven groups on two lines, the last group two characters long.
 */
object AddressGrouping {
    const val GROUP_SIZE = 4

    /** Groups per line, widest first: the first that fits the width is used. */
    val GROUPS_PER_LINE = listOf(6, 5, 4, 3, 2)

    fun groups(address: String): List<String> = address.chunked(GROUP_SIZE)

    fun lines(address: String, groupsPerLine: Int): List<List<String>> =
        groups(address).chunked(groupsPerLine.coerceAtLeast(1))

    /** The characters in a full line of [groupsPerLine] groups, the spaces between them included. */
    fun lineLength(groupsPerLine: Int): Int = groupsPerLine * GROUP_SIZE + (groupsPerLine - 1)

    /** The widest line the width takes, down to two groups when nothing wider fits. */
    fun groupsPerLine(fits: (Int) -> Boolean): Int = GROUPS_PER_LINE.firstOrNull(fits) ?: GROUPS_PER_LINE.last()
}
