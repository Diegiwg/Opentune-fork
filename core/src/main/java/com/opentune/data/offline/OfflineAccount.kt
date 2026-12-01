package com.opentune.data.offline

/**
 * An offline listener profile: a person the device knows, with their own
 * follows, that never signed in to YouTube Music.
 *
 * Offline accounts are the local side of a listener — the side that asks for
 * nothing from an account, and so needs no sign-in — and the only home their
 * follows have. A phone or a TV that never signed in still gets a person to
 * follow artists from, and that person is backed up and loaded through the
 * database file the accounts live in, like any other offline library.
 *
 * @param id Stable within the database; one account's follows are keyed by it.
 * @param name What the account is called, as the listener named it.
 * @param createdAt When the profile was made on this device.
 */
data class OfflineAccount(
    val id: String,
    val name: String,
    val createdAt: Long = System.currentTimeMillis(),
)
