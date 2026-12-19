package ma.ensa.atlas.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ma.ensa.atlas.AccountStore

val Ink = Color(0xff18322f)
val Green = Color(0xff126451)
val Mist = Color(0xffeef5f0)
val Paper = Color(0xfff9faf6)
val Muted = Color(0xff536863)
private val Border = Color(0xffd4dfd7)
private val panel = RoundedCornerShape(18.dp)

@Composable fun Action(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(10.dp),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
        colors = ButtonDefaults.buttonColors(backgroundColor = Green, contentColor = Color.White)) {
        Text(label, fontWeight = FontWeight.SemiBold)
    }
}
@Composable fun Hint(text: String) { Text(text, color = Muted, fontSize = 14.sp, lineHeight = 20.sp) }
@Composable fun Title(text: String) { Text(text, fontSize = 26.sp, color = Ink, fontWeight = FontWeight.SemiBold) }

@Composable fun Frame(
    session: Session, access: LocalAccess, accounts: AccountStore,
    platform: String, peer: String, pickPhoto: () -> Unit,
    savePhoto: (Photo) -> Unit, pairPanel: @Composable () -> Unit
) {
    val mode = access.mode
    MaterialTheme(colors = lightColors(primary = Green, secondary = Green, background = Paper, onSurface = Ink)) {
        Column(Modifier.fillMaxSize().background(Paper)) {
            Row(Modifier.fillMaxWidth().background(Ink).padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(32.dp).background(Color(0xffa6e1bd), RoundedCornerShape(9.dp)),
                    contentAlignment = Alignment.Center) { Text("A", color = Ink, fontSize = 21.sp, fontWeight = FontWeight.Bold) }
                Spacer(Modifier.width(10.dp))
                Text("AtlasLink", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                Text(platform, color = Color(0xffc1d6c9), fontSize = 13.sp)
            }
            if (session.phase == Phase.CHAT) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                Box(Modifier.widthIn(max = 960.dp).fillMaxSize().background(Color.White)) {
                    Chat(session, peer, mode, pickPhoto, savePhoto)
                }
            }
            else BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                val inset = if (maxWidth < 520.dp) 14.dp else 32.dp
                Column(Modifier.widthIn(max = 660.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(inset).background(Color.White, panel).border(1.dp, Border, panel).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (mode == AccessMode.Welcome) {
                        AccessPanel(access, accounts)
                    } else {
                        pairPanel()
                        if (session.notice.isNotEmpty()) Notice(session.notice)
                        if (session.phase == Phase.IDLE) {
                            val signedIn = mode as? AccessMode.SignedIn
                            Divider(color = Border)
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    signedIn?.let { "Signed in locally as ${it.username}" } ?: "Guest mode",
                                    Modifier.weight(1f), color = Muted, fontSize = 14.sp,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis
                                )
                                TextButton(onClick = {
                                    session.stop()
                                    access.leave()
                                }) { Text(if (signedIn != null) "Sign out" else "Switch mode") }
                            }
                        }
                    }
                }
            }
        }
    }
}
@Composable internal fun Notice(text: String) {
    Text(text, modifier = Modifier.fillMaxWidth().background(Color(0xfffff1d8), RoundedCornerShape(8.dp)).padding(10.dp),
        color = Color(0xff684d17), fontSize = 14.sp)
}
@Composable private fun Chat(
    session: Session, peer: String, mode: AccessMode, pickPhoto: () -> Unit, savePhoto: (Photo) -> Unit
) {
    var draft by remember { mutableStateOf("") }
    var details by remember { mutableStateOf(false) }
    var showingPhoto by remember { mutableStateOf<Photo?>(null) }
    var confirmEnd by remember { mutableStateOf(false) }
    if (confirmEnd) {
        AlertDialog(onDismissRequest = { confirmEnd = false },
            title = { Text("End this session?") },
            text = { Text("The chat will close on both devices. Save any photos you want to keep first.") },
            confirmButton = { TextButton(onClick = { session.stop("Session ended. Create a new invitation to pair again.") }) { Text("End session") } },
            dismissButton = { TextButton(onClick = { confirmEnd = false }) { Text("Keep chatting") } })
    }
    showingPhoto?.let { photo ->
        Dialog(onDismissRequest = { showingPhoto = null }) {
            Column(Modifier.fillMaxWidth().background(Color.White, panel).padding(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                PhotoImage(photo, "Shared photo", Modifier.fillMaxWidth().heightIn(max = 480.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { savePhoto(photo) }) { Text("Save photo") }
                    TextButton(onClick = { showingPhoto = null }) { Text("Close") }
                }
            }
        }
    }
    val list = rememberLazyListState()
    val lastId = session.lines.lastOrNull()?.id
    LaunchedEffect(lastId) { if (session.lines.isNotEmpty()) list.scrollToItem(session.lines.lastIndex) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(peer, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).background(Green, CircleShape))
                    Spacer(Modifier.width(6.dp)); Hint("Paired")
                }
            }
            TextButton(onClick = { details = !details }) { Text(if (details) "Hide details" else "Details") }
            TextButton(onClick = { confirmEnd = true }) { Text("End") }
        }
        Divider(color = Border)
        if (details) {
            Column(Modifier.fillMaxWidth().background(Mist).padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("Message encryption", color = Muted, fontSize = 14.sp)
                Text("AES-256-GCM", color = Ink, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                Text("Text, photos and delivery receipts", color = Ink, fontSize = 15.sp)
                Divider(Modifier.padding(vertical = 3.dp), color = Border)
                Text("Transport · " + session.transportProtocol, color = Ink, fontSize = 15.sp)
                Text(session.transportCipherSuite, color = Muted, fontSize = 14.sp)
                val signedIn = mode as? AccessMode.SignedIn
                Text(signedIn?.let { "Signed in locally as ${it.username}" } ?: "Guest mode",
                    color = Muted, fontSize = 14.sp)
            }
        }
        if (session.lines.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Hint("Send the first message to " + peer + ".")
            }
        } else {
            LazyColumn(Modifier.fillMaxWidth().weight(1f), state = list,
                contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(session.lines, key = { it.id.toString() + it.mine }) { msg ->
                    BoxWithConstraints(Modifier.fillMaxWidth(),
                        contentAlignment = if (msg.mine) Alignment.CenterEnd else Alignment.CenterStart) {
                        Column(Modifier.widthIn(max = maxWidth * 0.82f)
                            .clip(RoundedCornerShape(14.dp)).background(if (msg.mine) Green else Mist)
                            .padding(horizontal = 14.dp, vertical = 9.dp)) {
                            val photo = msg.photo
                            if (photo != null) {
                                PhotoImage(photo, "Open shared photo",
                                    Modifier.widthIn(max = 350.dp).heightIn(max = 270.dp)
                                        .clickable(onClickLabel = "Open photo") { showingPhoto = photo })
                            } else {
                                Text(msg.text, color = if (msg.mine) Color.White else Ink, fontSize = 18.sp, lineHeight = 24.sp)
                            }
                            msg.progress?.let { percent ->
                                LinearProgressIndicator(
                                    progress = percent / 100f,
                                    modifier = Modifier.width(96.dp).padding(top = 6.dp),
                                    color = Color.White, backgroundColor = Color(0xff398576)
                                )
                            }
                            if (msg.mine) Text(msg.status, color = Color(0xffe1f4ea), fontSize = 13.sp)
                        }
                    }
                }
            }
        }
        if (session.notice.isNotEmpty()) Notice(session.notice)
        Divider(color = Border)
        val photo = session.photoDraft
        if (photo != null) {
            Row(Modifier.fillMaxWidth().background(Color.White).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                PhotoImage(photo, "Selected photo", Modifier.size(52.dp))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text("Photo ready", color = Ink, fontWeight = FontWeight.SemiBold)
                    Hint(if (photo.bytes.size >= 1024) "${photo.bytes.size / 1024} KB" else "${photo.bytes.size} bytes")
                }
                TextButton(onClick = session::clearPhotoDraft) { Text("Remove") }
                Action("Send photo", !session.sendingPhoto, session::sendPhoto)
            }
        }
        if (session.loadingPhoto) LinearProgressIndicator(Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth().background(Color.White).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            val submit = { if (session.send(draft)) draft = "" }
            OutlinedTextField(value = draft, onValueChange = { draft = it }, modifier = Modifier.weight(1f),
                placeholder = { Text("Write a message") }, singleLine = true, shape = RoundedCornerShape(12.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { submit() }))
            Spacer(Modifier.width(4.dp))
            TextButton(onClick = pickPhoto,
                enabled = !session.loadingPhoto && !session.sendingPhoto && photo == null) { Text("Photo") }
            Action("Send", draft.isNotBlank(), submit)
        }
    }
}

@Composable private fun PhotoImage(photo: Photo, label: String, modifier: Modifier) {
    Image(photo.preview, label, modifier.clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Fit)
}
