package ma.ensa.atlas.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ma.ensa.atlas.AccountStore
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.security.GeneralSecurityException

sealed interface AccessMode {
    data object Welcome : AccessMode
    data object Guest : AccessMode
    data class SignedIn(val username: String) : AccessMode
}

class LocalAccess {
    var mode by mutableStateOf<AccessMode>(AccessMode.Welcome)
        private set

    fun continueAsGuest() { mode = AccessMode.Guest }
    fun signedIn(username: String) { mode = AccessMode.SignedIn(username) }
    fun leave() { mode = AccessMode.Welcome }
}

private enum class AccountPage(val title: String) {
    WELCOME("Welcome to AtlasLink"),
    SIGN_IN("Sign in"),
    CREATE("Create account")
}

@Composable internal fun AccessPanel(access: LocalAccess, accounts: AccountStore) {
    var page by remember { mutableStateOf(AccountPage.WELCOME) }
    Title(page.title)
    if (page == AccountPage.WELCOME) {
        Hint("Sign in to a local account or continue as a guest. Both modes pair with a QR code.")
        Action("Sign in") { page = AccountPage.SIGN_IN }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TextButton(onClick = { page = AccountPage.CREATE }) { Text("Create account") }
            TextButton(onClick = access::continueAsGuest) { Text("Continue as guest") }
        }
    } else {
        AccountForm(page == AccountPage.CREATE, accounts, access::signedIn) {
            page = AccountPage.WELCOME
        }
    }
}

@Composable private fun AccountForm(
    creating: Boolean,
    accounts: AccountStore,
    success: (String) -> Unit,
    back: () -> Unit
) {
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val canSubmit = username.isNotBlank() && password.isNotEmpty() &&
        (!creating || confirmation.isNotEmpty()) && !busy

    fun submit() {
        if (!canSubmit || busy) return
        if (creating && password != confirmation) {
            error = "The passwords do not match."
            return
        }

        val enteredName = username
        val enteredPassword = password.toCharArray()
        password = ""
        confirmation = ""
        error = ""
        busy = true
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val name = withContext(Dispatchers.IO) {
                    if (creating) accounts.create(enteredName, enteredPassword)
                    else accounts.signIn(enteredName, enteredPassword)
                }
                if (name == null) error = "Incorrect username or password for this device."
                else success(name)
            } catch (ex: FileAlreadyExistsException) {
                error = "That username already exists on this device."
            } catch (ex: IllegalArgumentException) {
                error = ex.message ?: "Check the username and password."
            } catch (ex: IOException) {
                error = "Could not access the local account. Try again or continue as a guest."
            } catch (ex: GeneralSecurityException) {
                error = "Could not verify the local account. Try again or continue as a guest."
            } finally {
                enteredPassword.fill('\u0000')
                busy = false
            }
        }
    }

    Hint(if (creating) "This account is stored on this device. Use a password with 15–128 characters."
        else "Use an account you previously created on this device.")
    val field = Modifier.widthIn(max = 420.dp).fillMaxWidth()
    val submitOnIme = KeyboardActions(onDone = { submit() })
    OutlinedTextField(username, { username = it }, field,
        enabled = !busy, singleLine = true, label = { Text("Username") },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next))
    OutlinedTextField(password, { password = it }, field,
        enabled = !busy, singleLine = true, label = { Text("Password") },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Password, imeAction = if (creating) ImeAction.Next else ImeAction.Done
        ),
        keyboardActions = if (creating) KeyboardActions.Default else submitOnIme)
    if (creating) {
        OutlinedTextField(confirmation, { confirmation = it }, field,
            enabled = !busy, singleLine = true, label = { Text("Confirm password") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            keyboardActions = submitOnIme)
    }
    if (error.isNotEmpty()) Notice(error)
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Action(if (creating) "Create account" else "Sign in", canSubmit, ::submit)
        TextButton(onClick = back, enabled = !busy) { Text("Back") }
    }
}
