package com.opentune.data.offline

import android.content.Context
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.opentune.data.DebugLog as Log
import com.opentune.data.releases.NewReleases
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * The offline listener profiles and the artists they follow, kept in the
 * device's own SQLite database.
 *
 * An offline account is a local person: where a signed-in one keeps its
 * follows on YouTube Music's cloud, an offline one keeps them here, so
 * following an artist needs no account and no sign-in at all — not on a phone
 * that never logged in, and not on a TV that signed in through a phone. The
 * accounts and their follows are one database file, and that file is the thing
 * that gets backed up and loaded through a copy of itself, so a whole offline
 * library travels from one device to another without a YouTube account in the
 * loop.
 */
object OfflineAccountStore {
    private const val TAG = "OfflineAccountStore"
    const val DATABASE_NAME = "opentune_offline.db"
    private const val DB_VERSION = 1
    private const val DEFAULT_ACCOUNT_NAME = "My music"

    private var context: Context? = null
    private var helper: SQLiteOpenHelper? = null
    private var currentId: String? = null

    private val json = Json { ignoreUnknownKeys = true }

    private val _accounts = MutableStateFlow<List<OfflineAccount>>(emptyList())
    val accounts: StateFlow<List<OfflineAccount>> = _accounts.asStateFlow()

    private val _current = MutableStateFlow<OfflineAccount?>(null)
    val currentAccount: StateFlow<OfflineAccount?> = _current.asStateFlow()

    private val _followed = MutableStateFlow<List<NewReleases.Followed>>(emptyList())
    val followed: StateFlow<List<NewReleases.Followed>> = _followed.asStateFlow()

    fun init(context: Context) {
        this.context = context.applicationContext
        if (helper == null) helper = OfflineHelper(context.applicationContext)
        val db = helper!!.writableDatabase
        // One database for the offline library: the accounts and their follows.
        runCatching { db.execSQL("CREATE TABLE IF NOT EXISTS accounts (id TEXT PRIMARY KEY, name TEXT NOT NULL, created_at INTEGER NOT NULL)") }.onFailure { Log.w(TAG, "Couldn't create the offline accounts table", it) }
        runCatching { db.execSQL("CREATE TABLE IF NOT EXISTS follows (account_id TEXT NOT NULL, browse_id TEXT NOT NULL, name TEXT NOT NULL, thumbnail_url TEXT, followed_at INTEGER NOT NULL, known TEXT NOT NULL, PRIMARY KEY (account_id, browse_id))") }.onFailure { Log.w(TAG, "Couldn't create the offline follows table", it) }
        migrateLegacy()
        refresh()
    }

    /** Re-reads the accounts and the follows they're held for. */
    fun refresh() {
        val accountsNow = loadAccounts()
        _accounts.value = accountsNow
        currentId = accountsNow.firstOrNull()?.id ?: createAccount(DEFAULT_ACCOUNT_NAME).id
        _current.value = _accounts.value.firstOrNull { it.id == currentId } ?: _accounts.value.lastOrNull()
        _followed.value = currentId?.let { loadFollows(it) }.orEmpty()
    }

    /** Makes a new offline profile and becomes it; the one it starts with has no follows. */
    fun createAccount(name: String? = null): OfflineAccount = createAccount(name?.takeIf { it.isNotBlank() } ?: DEFAULT_ACCOUNT_NAME)

    private fun createAccount(name: String): OfflineAccount {
        val account = OfflineAccount(UUID.randomUUID().toString(), name)
        db().insert("accounts", null, ContentValues().apply { put("id", account.id); put("name", account.name); put("created_at", account.createdAt) })
        currentId = account.id
        _current.value = account
        _followed.value = emptyList()
        _accounts.value = listOf(account) + _accounts.value.filterNot { it.id == account.id }
        return account
    }

    /** Takes an offline profile off this device; the one before it, if any, becomes current again. */
    fun deleteAccount(id: String) {
        _accounts.value = _accounts.value.filterNot { it.id == id }
        if (id != currentId) return
        val rest = _accounts.value
        currentId = rest.firstOrNull()?.id
        _current.value = rest.firstOrNull()
        _followed.value = currentId?.let { loadFollows(it) }.orEmpty()
        db().delete("follows", "account_id = ?", arrayOf(id))
        db().delete("accounts", "id = ?", arrayOf(id))
    }

    /** Makes [id] the offline profile whose follows are read. */
    fun selectAccount(id: String) {
        if (id == currentId) return
        currentId = id
        _current.value = _accounts.value.firstOrNull { it.id == id }
        _followed.value = loadFollows(id)
    }

    /** The offline listener's follows, for the account they're held for. */
    fun follows(): List<NewReleases.Followed> = followed.value

    /** Whether the artist whose page was asked about is followed by the current offline account. */
    fun isFollowed(browseId: String): Boolean = follows().any { it.browseId == browseId }

    /**
     * Follows the artist on the current offline account, as one of its new releases.
     * The releases already on the artist's page count as seen, so only newer ones are announced.
     */
    fun follow(browseId: String, name: String, thumbnailUrl: String?, known: Set<String>): Boolean {
        val id = currentId ?: return false
        val artist = NewReleases.Followed(browseId, name, thumbnailUrl, known, System.currentTimeMillis())
        val values = ContentValues().apply {
            put("account_id", id)
            put("browse_id", browseId)
            put("name", name)
            put("thumbnail_url", thumbnailUrl)
            put("followed_at", artist.followedAt)
            put("known", json.encodeToString(NewReleases.Followed.serializer(), artist))
        }
        if (db().update("follows", values, "account_id = ? AND browse_id = ?", arrayOf(id, browseId)) == 0) {
            db().insert("follows", null, values)
        }
        _followed.value = loadFollows(id)
        return true
    }

    /** Takes the current offline account's follow of the artist off, so no new releases are announced. */
    fun unfollow(browseId: String): Boolean {
        val id = currentId ?: return false
        val gone = db().delete("follows", "account_id = ? AND browse_id = ?", arrayOf(id, browseId)) > 0
        if (gone) _followed.value = loadFollows(id)
        return gone
    }

    /** Records what an artist's page held as seen, for the current offline account. */
    fun markReleases(artist: NewReleases.Followed) {
        val id = currentId ?: return
        val values = ContentValues().apply { put("known", json.encodeToString(NewReleases.Followed.serializer(), artist)) }
        db().update("follows", values, "account_id = ? AND browse_id = ?", arrayOf(id, artist.browseId))
        _followed.value = loadFollows(id)
    }

    /** The database file the offline accounts live in; a backup is made of this file. */
    fun databaseFile(): File = context?.applicationContext?.getDatabasePath(DATABASE_NAME) ?: throw IllegalStateException("OfflineAccountStore is not initialised")

    /**
     * Makes a backup of the offline database, to [target]; the accounts and their follows go in it.
     */
    fun backup(context: Context, target: File): Boolean = runCatching {
        val db = helper?.writableDatabase ?: throw IllegalStateException("OfflineAccountStore is not initialised")
        db.execSQL("PRAGMA wal_checkpoint(TRUNCATE)")
        val src = databaseFile()
        target.parentFile?.mkdirs()
        FileInputStream(src).use { input -> FileOutputStream(target).use { output -> input.copyTo(output) } }
    }.isSuccess

    /**
     * Loads the offline database back from [source], replacing the one this device holds; the
     * accounts and their follows come back with it.
     */
    fun restore(context: Context, source: File): Boolean = runCatching {
        val h = helper ?: throw IllegalStateException("OfflineAccountStore is not initialised")
        h.close()
        val dbFile = databaseFile()
        listOf(dbFile, File(dbFile.parentFile, dbFile.name + "-wal"), File(dbFile.parentFile, dbFile.name + "-shm")).forEach { runCatching { it.delete() }.getOrNull() }
        FileInputStream(source).use { input -> FileOutputStream(dbFile).use { output -> input.copyTo(output) } }
        h.writableDatabase
    }.isSuccess

    // ---- The database behind the accounts ----------------------------------------

    private fun db(): SQLiteDatabase = helper!!.writableDatabase

    private fun loadAccounts(): List<OfflineAccount> {
        val out = mutableListOf<OfflineAccount>()
        db().query("accounts", arrayOf("id", "name", "created_at"), null, null, null, null, "created_at ASC")?.use { c ->
            while (c.moveToNext()) out += OfflineAccount(c.getString(0), c.getString(1), c.getLong(2))
        }
        return out
    }

    private fun loadFollows(accountId: String): List<NewReleases.Followed> {
        val out = mutableListOf<NewReleases.Followed>()
        db().query("follows", null, "account_id = ?", arrayOf(accountId), null, null, null)?.use { c ->
            while (c.moveToNext()) {
                out += NewReleases.Followed(
                    browseId = c.getString(1),
                    name = c.getString(2),
                    thumbnailUrl = c.getString(3),
                    known = c.getString(5)?.let { runCatching { json.decodeFromString(NewReleases.Followed.serializer(), it).getOrNull()?.known }.getOrNull() } ?: emptySet(),
                    followedAt = c.getLong(4),
                )
            }
        }
        return out
    }

    /**
     * Brings follows an earlier version kept in one JSON file into the offline account they
     * belonged to, so nobody loses a follow when the store moves into the database.
     */
    private fun migrateLegacy() {
        val dir = context?.applicationContext?.filesDir ?: return
        val f = File(dir, "followed-artists.json")
        if (!f.exists()) return
        val text = runCatching { f.readText() }.getOrNull() ?: return
        val legacy = runCatching { json.decodeFromString(ListSerializer(NewReleases.Followed.serializer()), text) }.getOrNull() ?: return
        val accountId = currentId ?: createAccount(DEFAULT_ACCOUNT_NAME).id
        db().delete("follows", null, null)
        legacy.forEach { artist ->
            db().insert("follows", null, ContentValues().apply {
                put("account_id", accountId)
                put("browse_id", artist.browseId)
                put("name", artist.name)
                put("thumbnail_url", artist.thumbnailUrl)
                put("followed_at", artist.followedAt)
                put("known", json.encodeToString(NewReleases.Followed.serializer(), artist))
            })
        }
        Log.i(TAG, "Migrated ${legacy.size} followed artist(s) into the offline account")
    }

    private class OfflineHelper(context: Context) : SQLiteOpenHelper(context, DATABASE_NAME, null, DB_VERSION) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS accounts (id TEXT PRIMARY KEY, name TEXT NOT NULL, created_at INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE IF NOT EXISTS follows (account_id TEXT NOT NULL, browse_id TEXT NOT NULL, name TEXT NOT NULL, thumbnail_url TEXT, followed_at INTEGER NOT NULL, known TEXT NOT NULL, PRIMARY KEY (account_id, browse_id))")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            // One schema so far; a later version adds its own migration here.
        }
    }
}
