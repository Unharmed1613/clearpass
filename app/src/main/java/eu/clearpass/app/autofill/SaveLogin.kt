package eu.clearpass.app.autofill

import app.keemobile.kotpass.models.Entry
import eu.clearpass.app.vault.EntryDraft
import eu.clearpass.app.vault.Vault
import eu.clearpass.app.vault.addEntry
import eu.clearpass.app.vault.editEntry
import eu.clearpass.app.vault.filledDraft
import eu.clearpass.app.vault.hasPlaceholder
import eu.clearpass.app.vault.toDraft
import java.time.Instant
import java.util.UUID

/** What to do with a login the user wants to keep. */
sealed interface SavePlan {
    /** Already in the vault. */
    data object Known : SavePlan
    data object Add : SavePlan
    data class Update(val entryId: UUID) : SavePlan

    /** The user has to say which of these is meant, or that it is a new one. */
    data class Ask(val entryIds: List<UUID>) : SavePlan
}

fun Vault.planSave(target: FillTarget, login: Login): SavePlan {
    // A page could have a reference saved for itself and get another password filled in next time.
    if (hasPlaceholder(login.userName) || hasPlaceholder(login.password)) return SavePlan.Known
    val all = matches(target)
    val candidates = if (login.userName.isEmpty()) all else all.filter { filledDraft(it).userName.equals(login.userName, ignoreCase = true) }
    val only = candidates.singleOrNull()
    return when {
        candidates.any { filledDraft(it).password == login.password } -> SavePlan.Known
        candidates.isEmpty() -> SavePlan.Add
        only != null && login.userName.isNotEmpty() && only.check(target) == Check.FITS && only.isExactlyFor(target) -> SavePlan.Update(only.uuid)
        else -> SavePlan.Ask(candidates.map { it.uuid })
    }
}

/** A subdomain may be filled in, but it can have an account of its own. */
private fun Entry.isExactlyFor(target: FillTarget) = target !is FillTarget.Web || target.host in hosts()

/** Goes to the top level. [appName] is used as the title for an app. */
fun Vault.addLogin(target: FillTarget, login: Login, appName: String, now: Instant): Vault = when (target) {
    is FillTarget.Web -> {
        val address = (if (target.secure) "https://" else "http://") + target.host
        addEntry(root.uuid, EntryDraft(target.host, login.userName, login.password, address, ""), now)
    }
    is FillTarget.App -> addEntry(
        root.uuid, EntryDraft(appName.ifBlank { target.packageName }, login.userName, login.password, "", ""), now,
        AppLink(target.packageName, target.signatures).toFields(),
    )
}.first

/** The replaced password goes into the history. The user name changes only if there was none. */
fun Vault.updateLogin(entryId: UUID, login: Login, now: Instant): Vault {
    val old = requireNotNull(entry(entryId)) { "No such entry" }.toDraft()
    return editEntry(entryId, old.copy(userName = old.userName.ifEmpty { login.userName }, password = login.password), now)
}
