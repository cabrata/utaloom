package com.utaloom.data

import com.utaloom.innertube.YouTube
import com.utaloom.platform.writeTextAtomically
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json

/** One saved YouTube identity. Cookie stays local and never appears in UI, backup, or status text. */
@Serializable
data class SavedAccount(
    val cookie: String,
    val visitorData: String = "",
    val dataSyncId: String = "",
    val authUser: Int = 0,
    val name: String = "",
    val email: String = "",
    val avatar: String? = null,
) {
    /** dataSyncId separates profiles sharing one Google cookie; metadata is fallback for older logins. */
    val id: String
        get() = dataSyncId.ifBlank { "$email\n$name" }

    override fun toString(): String = "SavedAccount(credentials=redacted)"
}

private const val MAX_SAVED_ACCOUNTS = 32
private const val MAX_SAVED_ACCOUNTS_BYTES = 8 * 1024 * 1024
private const val MAX_ACCOUNT_TEXT = 4096
private const val MAX_ACCOUNT_NAME = 512
private const val MAX_ACCOUNT_EMAIL = 1024
private const val MAX_ACCOUNT_AVATAR = 4096

internal fun savedAccountCookieError(cookie: String): String? = when {
    cookie.isBlank() -> "Cookie is empty"
    cookie.toByteArray(Charsets.UTF_8).size > 16_384 -> "Cookie is too long"
    cookie.any { it.isISOControl() } -> "Cookie contains a control character"
    cookie.split(';').none { part ->
        part.trim().let {
            val key = it.substringBefore('=', "")
            val value = it.substringAfter('=', "")
            key in setOf("SAPISID", "__Secure-3PAPISID") && value.isNotBlank()
        }
    } -> "Cookie needs a nonempty SAPISID"
    else -> null
}

private fun validateText(value: String, max: Int, label: String) {
    require(value.length <= max && value.none { it.isISOControl() }) { "Invalid $label" }
}

internal fun validateSavedAccount(account: SavedAccount) {
    require(savedAccountCookieError(account.cookie) == null) { "Invalid saved account cookie" }
    require(account.authUser in 0..99) { "Invalid saved account authUser" }
    validateText(account.visitorData, MAX_ACCOUNT_TEXT, "visitorData")
    validateText(account.dataSyncId, MAX_ACCOUNT_TEXT, "dataSyncId")
    validateText(account.name, MAX_ACCOUNT_NAME, "account name")
    validateText(account.email, MAX_ACCOUNT_EMAIL, "account email")
    account.avatar?.let { validateText(it, MAX_ACCOUNT_AVATAR, "account avatar") }
    require(account.id.isNotBlank()) { "Saved account has no stable identity" }
}

private fun validateSavedAccounts(accounts: List<SavedAccount>) {
    require(accounts.size <= MAX_SAVED_ACCOUNTS) { "Too many saved accounts" }
    accounts.forEach(::validateSavedAccount)
    require(accounts.map { it.id }.distinct().size == accounts.size) { "Duplicate saved account identity" }
}

/** Serializer validates decoded JSON before it reaches app state. It never evaluates JSON as code. */
private object SavedAccountsSerializer : KSerializer<List<SavedAccount>> {
    private val delegate = ListSerializer(SavedAccount.serializer())
    override val descriptor: SerialDescriptor = delegate.descriptor

    override fun serialize(encoder: Encoder, value: List<SavedAccount>) {
        validateSavedAccounts(value)
        delegate.serialize(encoder, value)
    }

    override fun deserialize(decoder: Decoder): List<SavedAccount> = delegate.deserialize(decoder).also(::validateSavedAccounts)
}

private val savedAccountsJson = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = false }

internal fun encodeSavedAccounts(accounts: List<SavedAccount>): String = savedAccountsJson.encodeToString(SavedAccountsSerializer, accounts)
internal fun decodeSavedAccounts(text: String): List<SavedAccount> {
    require(text.toByteArray(Charsets.UTF_8).size <= MAX_SAVED_ACCOUNTS_BYTES) { "Saved account file is too large" }
    return try { savedAccountsJson.decodeFromString(SavedAccountsSerializer, text) }
    catch (_: Exception) { throw IllegalArgumentException("Invalid saved accounts JSON") }
}

/** Replace same identity in place. New identities append. */
internal fun upsertSavedAccount(accounts: List<SavedAccount>, account: SavedAccount): List<SavedAccount> {
    validateSavedAccount(account)
    val index = accounts.indexOfFirst { it.id == account.id }
    if (index < 0) return (accounts + account).also(::validateSavedAccounts)
    val merged = account.copy(avatar = account.avatar ?: accounts[index].avatar)
    return accounts.mapIndexed { i, saved -> if (i == index) merged else saved }.also(::validateSavedAccounts)
}

internal fun removeSavedAccount(accounts: List<SavedAccount>, id: String): List<SavedAccount> =
    accounts.filterNot { it.id == id }.also(::validateSavedAccounts)

internal fun Settings.toSavedAccountOrNull(): SavedAccount? {
    val candidate = cookie?.let {
        SavedAccount(
            cookie = it,
            visitorData = visitorData.orEmpty(),
            dataSyncId = dataSyncId.orEmpty(),
            authUser = authUser,
            name = accountName.orEmpty(),
            email = accountEmail.orEmpty(),
            avatar = accountAvatar,
        )
    } ?: return null
    return runCatching { validateSavedAccount(candidate) }.getOrNull()?.let { candidate }
}

/** Dedicated credential store. Backup only serializes its reviewed Settings allowlist, never this file. */
object SavedAccounts {
    private val file = Paths.dir.resolve("saved-accounts.json")
    private val loaded = runCatching {
        if (!file.exists()) emptyList() else {
            require(file.isFile && file.length() <= MAX_SAVED_ACCOUNTS_BYTES) { "Invalid saved account file" }
            val bytes = file.inputStream().use { it.readNBytes(MAX_SAVED_ACCOUNTS_BYTES + 1) }
            require(bytes.size <= MAX_SAVED_ACCOUNTS_BYTES) { "Saved account file is too large" }
            decodeSavedAccounts(Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString())
        }
    }
    private val mutableState = MutableStateFlow(loaded.getOrDefault(emptyList()))
    private val lock = Any()

    val state: StateFlow<List<SavedAccount>> = mutableState.asStateFlow()
    val loadFailed: Boolean = loaded.isFailure

    fun activeId(settings: Settings = Stores.settings.value): String? = settings.toSavedAccountOrNull()?.id

    /** Explicit action only. Login flows never call this implicitly. */
    fun saveCurrent(): Boolean = synchronized(lock) {
        val current = Stores.settings.value.toSavedAccountOrNull() ?: return@synchronized false
        saveLocked(upsertSavedAccount(accountsLocked(), current))
        true
    }

    /** Activate only an account already present in the validated local store. */
    fun activate(account: SavedAccount): Boolean = synchronized(lock) {
        validateSavedAccount(account)
        val accounts = accountsLocked()
        val target = accounts.firstOrNull { it == account } ?: return@synchronized false
        if (activeId() == target.id) return@synchronized true
        val current = Stores.settings.value
        val outgoing = current.toSavedAccountOrNull()
        check(current.cookie.isNullOrBlank() || outgoing != null) { "Current account could not be saved; sign out explicitly before switching" }
        val saved = outgoing?.let { upsertSavedAccount(accounts, it) } ?: accounts

        stopAccountWorkLocked()
        Stores.settings.flush()
        if (saved != accounts) saveLocked(saved)
        changeSessionLocked(target)
        true
    }

    /** Remove one saved identity. Removing active identity also signs out, preserving authUser. */
    fun remove(id: String): Boolean = synchronized(lock) {
        val accounts = accountsLocked()
        if (accounts.none { it.id == id }) return@synchronized false
        val active = activeId() == id
        if (active) {
            stopAccountWorkLocked()
            Stores.settings.flush()
        }
        saveLocked(removeSavedAccount(accounts, id))
        if (active) {
            try { changeSessionLocked(null) }
            catch (failure: Exception) {
                runCatching { saveLocked(accounts) }.exceptionOrNull()?.let(failure::addSuppressed)
                throw failure
            }
        }
        true
    }

    /** Sign out without deleting any explicitly saved identities. */
    fun signOut() = synchronized(lock) {
        stopAccountWorkLocked()
        Stores.settings.flush()
        changeSessionLocked(null)
    }

    private fun accountsLocked(): List<SavedAccount> {
        check(!loadFailed) { "Saved accounts could not be loaded; existing file was kept" }
        return mutableState.value
    }

    private fun saveLocked(accounts: List<SavedAccount>) {
        // Explicit writes only: a failed action must not be retried later by a debounce.
        writeTextAtomically(file, encodeSavedAccounts(accounts), MAX_SAVED_ACCOUNTS_BYTES)
        mutableState.value = accounts
    }

    private fun stopAccountWorkLocked() {
        AccountSync.cancelImport()
        AccountSync.setLikeSync(false)
        // Keep consent off even if AccountSync has already stopped during app shutdown.
        Stores.settings.update { it.copy(syncAccountLikes = false) }
    }

    private fun changeSessionLocked(account: SavedAccount?) {
        val previous = Stores.settings.value
        Stores.settings.update {
            it.copy(
                cookie = account?.cookie,
                visitorData = account?.visitorData?.ifBlank { null },
                dataSyncId = account?.dataSyncId?.ifBlank { null },
                authUser = account?.authUser ?: it.authUser.coerceIn(0, 99),
                accountName = account?.name?.ifBlank { null },
                accountEmail = account?.email?.ifBlank { null },
                accountAvatar = account?.avatar,
                syncAccountLikes = false,
            )
        }
        try {
            // Keep live credentials unchanged until replacement is on disk.
            Stores.settings.flush()
            applyCredentials(Stores.settings.value)
            Stores.settings.flush()
        } catch (failure: Exception) {
            Stores.settings.update {
                it.copy(
                    cookie = previous.cookie,
                    visitorData = previous.visitorData,
                    dataSyncId = previous.dataSyncId,
                    authUser = previous.authUser,
                    accountName = previous.accountName,
                    accountEmail = previous.accountEmail,
                    accountAvatar = previous.accountAvatar,
                    syncAccountLikes = false,
                )
            }
            runCatching { applyCredentials(Stores.settings.value) }.exceptionOrNull()?.let(failure::addSuppressed)
            runCatching { Stores.settings.flush() }.exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
    }

    private fun applyCredentials(settings: Settings) {
        YouTube.extractionTransport().innerTube.replaceSession(
            cookie = settings.cookie,
            visitorData = settings.visitorData,
            dataSyncId = settings.dataSyncId,
            authUser = settings.authUser.toString(),
            useLoginForBrowse = settings.useLoginForBrowse,
        )
    }
}
