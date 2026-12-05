package com.swedishfrenchpress.felt.Views.Components

fun cashuTokenShareContent(token: String): String {
    val trimmed = token.trim()
    return if (trimmed.startsWith("cashu:", ignoreCase = true)) trimmed else "cashu:$trimmed"
}
