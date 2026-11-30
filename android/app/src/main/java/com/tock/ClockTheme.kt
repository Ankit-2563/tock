package com.tock

enum class ClockTheme(
    val id: String,
    val displayName: String
) {
    NO_DRAMA(id = "no_drama", displayName = "No Drama");

    companion object {
        fun byId(@Suppress("UNUSED_PARAMETER") id: String): ClockTheme = NO_DRAMA
    }
}
