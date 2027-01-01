package com.twoofus.app

import android.util.Rational
import android.os.Build
import android.app.PictureInPictureParams
import android.Manifest
import android.app.AppOpsManager
import android.content.ContentResolver
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import android.util.Base64
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.*
import org.osmdroid.config.Configuration
import android.content.Context
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import android.content.ContentValues
import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import android.app.NotificationManager
import android.media.RingtoneManager
import java.io.ByteArrayOutputStream
import java.time.LocalDate

private val db get() = FirebaseFirestore.getInstance()
private val uid get() = FirebaseAuth.getInstance().currentUser!!.uid
private fun user(id: String) = db.collection("users").document(id)

/** A small copy of a picture, stored as text in the profile. */
fun shrink(resolver: ContentResolver, uri: Uri): String {
    val image = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { d, info, _ ->
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val scale = 160f / maxOf(info.size.width, info.size.height)
        d.setTargetSize((info.size.width * scale).toInt(), (info.size.height * scale).toInt())
    }
    val out = ByteArrayOutputStream()
    image.compress(Bitmap.CompressFormat.JPEG, 80, out)
    return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
}

class MainActivity : ComponentActivity() {
    /** A song link sent here with another app's Share button. */
    private var sharedText by mutableStateOf<String?>(null)

    private fun takeShared(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND) sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)?.take(400)
    }

    // the floating window: "canFloat" while a song plays on the Listen screen
    private var floating by mutableStateOf(false)
    private var canFloat = false

    private fun floatParams() = PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).apply {
        if (Build.VERSION.SDK_INT >= 31) setAutoEnterEnabled(canFloat)
    }.build()

    // Android 12 and newer does this by itself
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < 31 && canFloat) runCatching { enterPictureInPictureMode(floatParams()) }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        floating = isInPictureInPictureMode
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeShared(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Configuration.getInstance().userAgentValue = packageName
        Prefs.load(this)
        if (savedInstanceState == null) takeShared(intent)
        setContent {
            val signedInNow = FirebaseAuth.getInstance().currentUser?.isAnonymous == false
            var light by remember { mutableStateOf(!signedInNow) }
            val dark = !light && isDark()
            SideEffect {
                val bars = WindowCompat.getInsetsController(window, window.decorView)
                bars.isAppearanceLightStatusBars = !dark
                bars.isAppearanceLightNavigationBars = !dark
            }
            AppTheme(dark) {
                val auth = FirebaseAuth.getInstance()
                var signedIn by remember { mutableStateOf(auth.currentUser?.isAnonymous == false) }
                // the login page keeps its light map design
                SideEffect { light = !signedIn }
                if (signedIn) Home(onLogOut = {
                    // stop sharing first, while the account can still erase its live details
                    startService(Intent(this, ShareService::class.java).setAction("stop"))
                    window.decorView.postDelayed({
                        signedIn = false
                        auth.signOut()
                    }, 800)
                }) else AuthScreen { signedIn = true }
            }
        }
    }

    private fun toast(text: String?) = Toast.makeText(this, text ?: "Something went wrong", Toast.LENGTH_LONG).show()

    @Composable
    private fun Home(onLogOut: () -> Unit) {
        var mine by remember { mutableStateOf<Map<String, Any>>(emptyMap()) }
        DisposableEffect(Unit) {
            val l = user(uid).addSnapshotListener { s, _ -> mine = s?.data ?: emptyMap() }
            onDispose { l.remove() }
        }
        val code = mine["pair"] as? String
        var members by remember { mutableStateOf<List<String>>(emptyList()) }
        var anniversary by remember { mutableStateOf<LocalDate?>(null) }
        DisposableEffect(code) {
            members = emptyList()
            anniversary = null
            val l = code?.let { c ->
                db.collection("pairs").document(c).addSnapshotListener { s, _ ->
                    members = (s?.get("members") as? List<*>)?.filterIsInstance<String>() ?: emptyList()
                    anniversary = parseDate(s?.getString("anniversary"))
                    if (s != null && !s.exists() && !s.metadata.isFromCache && !s.metadata.hasPendingWrites()) {
                        startService(Intent(this@MainActivity, ShareService::class.java).setAction("stop"))
                        user(uid).set(mapOf("pair" to FieldValue.delete()), SetOptions.merge())
                    }
                }
            }
            onDispose { l?.remove() }
        }
        val me = uid
        val partnerId = members.firstOrNull { it != me }

        var partner by remember { mutableStateOf<Map<String, Any>>(emptyMap()) }
        DisposableEffect(partnerId) {
            partner = emptyMap()
            val l = partnerId?.let { id -> user(id).addSnapshotListener { s, _ -> partner = s?.data ?: emptyMap() } }
            onDispose { l?.remove() }
        }

        val pair = if (code != null && partnerId != null) db.collection("pairs").document(code) else null
        var items by remember { mutableStateOf<List<Item>>(emptyList()) }
        var pings by remember { mutableStateOf<List<Ping>>(emptyList()) }
        DisposableEffect(pair?.id) {
            items = emptyList()
            pings = emptyList()
            val a = pair?.collection("items")?.orderBy("at", Query.Direction.DESCENDING)?.limit(300)
                ?.addSnapshotListener { s, _ ->
                    s?.let { found -> items = found.documents.map { Item.of(it.id, it.data ?: emptyMap()) } }
                }
            val b = pair?.collection("photos")?.orderBy("at", Query.Direction.DESCENDING)?.limit(40)
                ?.addSnapshotListener { s, _ ->
                    s?.let { found -> pings = found.documents.map { Ping.of(it.id, it.data ?: emptyMap()) } }
                }
            onDispose { a?.remove(); b?.remove() }
        }

        var tab by remember { mutableIntStateOf(0) }
        // a screen opened on top of the tabs
        var page by remember { mutableStateOf<String?>(null) }
        var selected by remember { mutableIntStateOf(1) }
        var songDraft by remember { mutableStateOf("") }
        var watchFull by remember { mutableStateOf(false) }
        var music by remember { mutableStateOf<Music?>(null) }
        // a call that is ringing this phone
        var ringing by remember { mutableStateOf<String?>(null) }
        var ringingVideo by remember { mutableStateOf(false) }
        BackHandler(enabled = page != null || tab != 0) { if (page != null) page = null else tab = 0 }

        val paired = pair != null
        val partnerName = partner["name"] as? String ?: "Partner"
        val unread = items.count { it.from != me && me !in it.seenBy }
        val newPing = pings.any { it.from != me && me !in it.seenBy && me !in it.deletedBy }

        fun send(type: String, text: String = "", replyTo: String = "") {
            pair?.collection("items")?.add(mapOf("from" to me, "type" to type, "text" to text, "replyTo" to replyTo,
                "at" to System.currentTimeMillis(), "seenBy" to listOf(me)))
                ?.addOnFailureListener { toast(it.message) }
        }
        fun setAnniversary(date: LocalDate) {
            pair?.update("anniversary", date.toString())?.addOnFailureListener { toast(it.message) }
        }

        LaunchedEffect(sharedText, paired) {
            val text = sharedText
            if (text != null && paired) {
                if (youtubeId(text) != null) {
                    songDraft = text
                    page = "listen"
                } else {
                    send("song", text)
                    page = "chat"
                }
                sharedText = null
            }
        }
        // opening the chat or the archive marks what arrived as read
        LaunchedEffect(page, unread, newPing) {
            if (page == "chat") items.filter { it.from != me && me !in it.seenBy }.forEach {
                pair?.collection("items")?.document(it.id)?.update("seenBy", FieldValue.arrayUnion(me))
            }
            if (page == "archive") pings.filter { it.from != me && me !in it.seenBy }.forEach {
                pair?.collection("photos")?.document(it.id)?.update("seenBy", FieldValue.arrayUnion(me))
            }
        }
        DisposableEffect(pair?.id) {
            music = null
            ringing = null
            val a = pair?.collection("live")?.document("music")?.addSnapshotListener { s, _ -> music = Music.of(s?.data) }
            val b = pair?.collection("calls")?.document("current")?.addSnapshotListener { s, _ ->
                val fresh = System.currentTimeMillis() - (s?.getLong("at") ?: 0L) < 45_000
                ringing = if (s?.getString("state") == "ringing" && s.getString("from") != me && fresh)
                    s.getString("id") else null
                ringingVideo = s?.getBoolean("video") == true
                if (ringing == null) getSystemService(NotificationManager::class.java).cancel(CallService.RING_ID)
            }
            onDispose { a?.remove(); b?.remove() }
        }

        fun share(playing: Boolean, position: Double, video: String) {
            pair?.collection("live")?.document("music")?.set(mapOf("video" to video, "playing" to playing,
                "position" to position, "at" to System.currentTimeMillis(), "by" to (music?.by ?: me)))
                ?.addOnFailureListener { toast(it.message) }
        }
        fun play(video: String) {
            pair?.collection("live")?.document("music")?.set(mapOf("video" to video, "playing" to true,
                "position" to 0.0, "at" to System.currentTimeMillis(), "by" to me))
                ?.addOnFailureListener { toast(it.message) }
            page = "listen"
        }

        // the call buttons need the microphone first, and the camera for video
        var afterMic by remember { mutableStateOf<(() -> Unit)?>(null) }
        val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            if (results.values.all { it }) afterMic?.invoke()
            else toast("Allow the microphone and camera for 360 Five to make calls")
            afterMic = null
        }
        fun withPermissions(video: Boolean, action: () -> Unit) {
            val needed = if (video) arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
                else arrayOf(Manifest.permission.RECORD_AUDIO)
            if (needed.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) action()
            else {
                afterMic = action
                askMic.launch(needed)
            }
        }
        fun startCall(action: String, id: String?, video: Boolean) = withPermissions(video) {
            startForegroundService(Intent(this, CallService::class.java).setAction(action)
                .putExtra("code", code).putExtra("id", id).putExtra("name", partnerName).putExtra("video", video))
        }
        fun call(video: Boolean = false) {
            if (partner["sharing"] != true) toast("$partnerName's sharing is off. They'll only ring if the app is open.")
            startCall("start", null, video)
        }

        val inCall = Call.state != null
        val incoming = !inCall && ringing != null
        // lets an incoming call show over the lock screen
        SideEffect {
            setShowWhenLocked(inCall || incoming)
            setTurnScreenOn(incoming)
        }
        // with sharing off there is no ringing notification, so the screen rings itself
        DisposableEffect(incoming) {
            val tone = if (incoming && mine["sharing"] != true)
                RingtoneManager.getRingtone(this@MainActivity, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE))
                else null
            tone?.play()
            onDispose { tone?.stop() }
        }
        if (inCall || incoming) {
            CallScreen(partnerName, incoming,
                onAnswer = { startCall("answer", ringing, ringingVideo) },
                onHangUp = {
                    if (incoming) {
                        pair?.collection("calls")?.document("current")?.update("state", "ended")
                        ringing = null
                    } else CallService.send(this@MainActivity, "hangup")
                },
                onMute = { CallService.send(this@MainActivity, "mute") },
                onSpeaker = { CallService.send(this@MainActivity, "speaker") },
                video = if (incoming) ringingVideo else Call.video,
                onCamera = { CallService.send(this@MainActivity, "camera") },
                onFlip = { CallService.send(this@MainActivity, "flip") },
                person = partner)
            return
        }

        // the switch is saved online, but the service can have been closed: start it again
        val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current
        val shouldShare = mine["sharing"] == true
        DisposableEffect(lifecycle, shouldShare) {
            val watcher = androidx.lifecycle.LifecycleEventObserver { _, event ->
                if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME && shouldShare && !ShareService.running &&
                    checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED &&
                    hasUsageAccess()
                ) runCatching { startForegroundService(Intent(this@MainActivity, ShareService::class.java)) }
            }
            lifecycle.lifecycle.addObserver(watcher)
            onDispose { lifecycle.lifecycle.removeObserver(watcher) }
        }

        val askSharing = sharingSwitch()
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
            if (uri != null) user(uid).set(mapOf("photo" to shrink(contentResolver, uri)), SetOptions.merge())
        }
        var cameraAllowed by remember {
            mutableStateOf(checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
        }
        val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            cameraAllowed = it
            if (!it) toast("Allow the camera for 360 Five in your phone's settings")
        }
        var places by remember { mutableStateOf(Places.all(this).keys.sorted()) }

        SideEffect {
            canFloat = page == "listen" && paired && music?.playing == true
            runCatching { setPictureInPictureParams(floatParams()) }
        }

        if (page == "ping" && paired) {
            LaunchedEffect(Unit) { if (!cameraAllowed) askCamera.launch(Manifest.permission.CAMERA) }
            QuickPingScreen(partnerName, cameraAllowed,
                onAllow = { askCamera.launch(Manifest.permission.CAMERA) },
                onClose = { page = null },
                onArchive = { page = "archive" },
                onSend = { image ->
                    pair?.collection("photos")?.add(mapOf("from" to me, "image" to image,
                        "at" to System.currentTimeMillis(), "seenBy" to listOf(me), "deletedBy" to emptyList<String>()))
                        ?.addOnFailureListener { toast(it.message) }
                    toast("Ping sent")
                    page = null
                },
                onFail = ::toast)
            return
        }

        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    page == "chat" && paired -> ChatScreen(items, me, partnerName, pair!!, onBack = { page = null },
                        onCall = { call() },
                        onVideo = { call(true) },
                        onSend = { text, replyTo -> send("msg", text, replyTo) },
                        onHeart = { send("heart") },
                        onPlay = ::play,
                        onOpen = { open(Intent(Intent.ACTION_VIEW, Uri.parse(it))) })
                    page == "listen" && paired -> ListenScreen(music, partnerName, me, songDraft,
                        onBack = { page = null },
                        onPlay = { video ->
                            play(video)
                            send("song", "https://youtu.be/$video")
                            songDraft = ""
                        },
                        onControl = { playing, position -> music?.let { share(playing, position, it.video) } },
                        onBrowse = { open(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com"))) },
                        onStop = { pair?.collection("live")?.document("music")?.delete() },
                        floating = floating,
                        full = watchFull,
                        onFull = { watchFull = it })
                    page == "countdown" && paired -> CountdownScreen(anniversary, partnerName,
                        parseDate(partner["birthday"] as? String), parseDate(mine["birthday"] as? String),
                        onBack = { page = null }, onAnniversary = ::setAnniversary)
                    page == "archive" && paired -> ArchiveScreen(pings, me, partnerName, onBack = { page = null },
                        onDownload = ::download,
                        onDelete = {
                            pair?.collection("photos")?.document(it.id)?.update("deletedBy", FieldValue.arrayUnion(me))
                        })
                    page == "history" && partnerId != null -> History(partnerId, partner) { page = null }
                    page == "profile" -> Profile(mine,
                        onPhoto = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                        onBack = { page = null })
                    tab == 0 -> {
                        val usage = partnerUsage(partnerId, partner["sharing"] == true)
                        HomeScreen(mine, if (paired) partner else null, appStreaks(usage, LocalDate.now()),
                            newPingFrom = if (newPing && Prefs.isOn(this@MainActivity, "all")) partnerName else null,
                            unread = unread,
                            onViewPing = { page = "archive" },
                            onPartner = { selected = 1; tab = 2 },
                            onMe = { selected = 0; tab = 2 },
                            onSharing = askSharing,
                            onStatus = { emoji, status ->
                                user(uid).set(mapOf("emoji" to emoji, "status" to status), SetOptions.merge())
                                toast("Status updated")
                            },
                            onCountdown = { page = "countdown" },
                            onMessage = { page = "chat" },
                            onCall = { call() },
                            onSong = { page = "listen" },
                            onHeart = { send("heart"); toast("Heart sent ❤️") },
                            onAlert = { type ->
                                user(uid).set(mapOf("alert" to mapOf("type" to type, "at" to System.currentTimeMillis())),
                                    SetOptions.merge())
                                toast(if (type == "sos") "SOS sent" else "Check-in sent")
                            },
                            onConnect = { tab = 3 },
                            anniversary = anniversary)
                        if (paired) QuickPingTab(Modifier.align(Alignment.BottomEnd).padding(bottom = 12.dp)) {
                            page = "ping"
                        }
                    }
                    tab == 1 -> Stats(mine, partnerId, partner)
                    tab == 2 -> {
                        val lat = mine["lat"] as? Double
                        val lng = mine["lng"] as? Double
                        LocationScreen(mine, if (paired) partner else null, selected, { selected = it }, places,
                            canSave = mine["sharing"] == true && lat != null && lng != null,
                            onSave = { name ->
                                if (lat != null && lng != null) Places.save(this@MainActivity, name, lat, lng)
                                places = Places.all(this@MainActivity).keys.sorted()
                            },
                            onRemove = {
                                Places.remove(this@MainActivity, it)
                                places = Places.all(this@MainActivity).keys.sorted()
                            },
                            onHistory = { if (paired) page = "history" else toast("Connect with your partner first") })
                    }
                    else -> {
                        val dark = isDark()
                        MoreScreen(code, if (paired) partnerName else null, anniversary, Prefs.chart, dark,
                            isOn = { Prefs.isOn(this@MainActivity, it) },
                            onSwitch = { key, on -> Prefs.set(this@MainActivity, key, on) },
                            onChart = { Prefs.chooseChart(this@MainActivity, it) },
                            onDark = { Prefs.chooseTheme(this@MainActivity, if (it) "dark" else "light") },
                            onProfile = { page = "profile" },
                            onCreate = ::createPair,
                            onConnect = ::joinPair,
                            onUnpair = { code?.let(::unpair) },
                            onAnniversary = ::setAnniversary,
                            onLogOut = onLogOut)
                    }
                }
            }
            // the chat keeps the whole screen, so the keyboard doesn't squeeze it
            if (!floating && !(page == "listen" && watchFull) && page != "chat" && page != "history") BottomBar(tab) { tab = it; page = null }
        }
    }

    /** Saves a ping to the phone's gallery. */
    private fun download(ping: Ping) {
        runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "ping-${ping.at}.jpg")
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/360 Five")
            }
            val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)!!
            contentResolver.openOutputStream(uri)!!.use { it.write(Base64.decode(ping.image, Base64.NO_WRAP)) }
        }.onSuccess { toast("Saved to your gallery") }.onFailure { toast(it.message) }
    }

    private fun open(intent: Intent) {
        runCatching { startActivity(intent) }.onFailure { toast("No app on this phone can open that") }
    }

    @Composable
    private fun History(partnerId: String, partner: Map<String, Any>, onBack: () -> Unit) {
        var showPartner by remember { mutableStateOf(true) }
        var days by remember { mutableStateOf<List<Pair<LocalDate, List<TrailPoint>>>>(emptyList()) }
        val id = if (showPartner) partnerId else uid
        val hidden = showPartner && partner["sharing"] != true

        DisposableEffect(id, hidden) {
            days = emptyList()
            // one document per day, named by its date; the newest day goes first
            val l = if (hidden) null else user(id).collection("trails")
                .addSnapshotListener { found, _ ->
                    days = found?.documents?.mapNotNull { s ->
                        val date = parseDate(s.id) ?: return@mapNotNull null
                        val points = (s.get("points") as? List<*>)?.mapNotNull point@{ raw ->
                            val p = raw as? Map<*, *> ?: return@point null
                            TrailPoint(p["t"] as? Long ?: return@point null,
                                p["lat"] as? Double ?: return@point null,
                                p["lng"] as? Double ?: return@point null, p["start"] == true,
                                p["place"] as? String ?: "")
                        }?.sortedBy { it.at }.orEmpty()
                        if (points.isEmpty()) null else date to points
                    }?.sortedByDescending { it.first }.orEmpty()
                }
            onDispose { l?.remove() }
        }

        var mine by remember { mutableStateOf<Map<String, Any>>(emptyMap()) }
        DisposableEffect(Unit) {
            val l = user(uid).addSnapshotListener { s, _ -> mine = s?.data ?: emptyMap() }
            onDispose { l.remove() }
        }
        val partnerName = partner["name"] as? String ?: "Partner"

        HistoryScreen(if (showPartner) partner else mine,
            if (showPartner) partnerName else mine["name"] as? String ?: "Me",
            partnerName, showPartner, { showPartner = it }, hidden, days, onBack) {
            user(uid).collection("trails").get().addOnSuccessListener { found ->
                found.documents.forEach { it.reference.delete() }
                toast("Location history deleted")
            }.addOnFailureListener { toast(it.message) }
        }
    }

    @Composable
    private fun Profile(mine: Map<String, Any>, onPhoto: () -> Unit, onBack: () -> Unit) {
        val auth = FirebaseAuth.getInstance()
        val email = auth.currentUser?.email ?: ""
        ProfileScreen(
            data = mine,
            email = email,
            onBack = onBack,
            onSave = {
                user(uid).set(it.toMap(), SetOptions.merge())
                toast("Profile saved")
            },
            onPhoto = onPhoto,
            onEmail = { wanted ->
                auth.currentUser?.verifyBeforeUpdateEmail(wanted)
                    ?.addOnSuccessListener { toast("Check $wanted and tap the link to confirm") }
                    ?.addOnFailureListener {
                        toast(if (it is FirebaseAuthRecentLoginRequiredException)
                            "Log out, log in again, then change your email" else it.message)
                    }
            },
            onPassword = {
                auth.sendPasswordResetEmail(email)
                    .addOnSuccessListener { toast("Password link sent to $email") }
                    .addOnFailureListener { toast(it.message) }
            },
        )
    }

    private fun createPair() {
        val code = (1..8).map { "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".random(kotlin.random.Random(java.security.SecureRandom().nextLong())) }.joinToString("")
        db.batch()
            .set(db.collection("pairs").document(code), mapOf("members" to listOf(uid)))
            .set(user(uid), mapOf("pair" to code), SetOptions.merge())
            .commit()
            .addOnFailureListener { toast(it.message) }
    }

    private fun joinPair(entered: String) {
        val ref = db.collection("pairs").document(entered)
        ref.get().addOnSuccessListener { s ->
            val owner = (s.get("members") as? List<*>)?.singleOrNull() as? String
            if (owner == null) toast("That code isn't available")
            else db.batch()
                .update(ref, "members", listOf(owner, uid))
                .set(user(uid), mapOf("pair" to entered), SetOptions.merge())
                .commit()
                .addOnFailureListener { toast(it.message) }
        }.addOnFailureListener { toast(it.message) }
    }

    private fun unpair(code: String) {
        startService(Intent(this, ShareService::class.java).setAction("stop"))
        db.collection("pairs").document(code).delete()
        user(uid).set(mapOf("pair" to FieldValue.delete()), SetOptions.merge())
    }

    private fun hasUsageAccess() = getSystemService(AppOpsManager::class.java)
        .unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName) == AppOpsManager.MODE_ALLOWED

    @Composable
    private fun sharingSwitch(): (Boolean) -> Unit {
        val context = LocalContext.current
        val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
        return { wanted ->
            val prefs = getSharedPreferences("settings", Context.MODE_PRIVATE)
            val canDetect = checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED
            val service = Intent(context, ShareService::class.java)
            val located = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            val notifies = getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled()
            when {
                !wanted -> startService(service.setAction("stop"))
                !located || !notifies -> {
                    toast("Allow location and notifications, then switch on again")
                    ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION, "android.permission.POST_NOTIFICATIONS"))
                }
                !hasUsageAccess() -> {
                    toast("Allow usage access for 360 Five, then switch on again")
                    startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                }
                !canDetect && !prefs.getBoolean("askedMotion", false) -> {
                    prefs.edit().putBoolean("askedMotion", true).apply()
                    toast("Allow physical activity to show walking or driving, then switch on again")
                    ask.launch(arrayOf(Manifest.permission.ACTIVITY_RECOGNITION))
                }
                checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED &&
                    !prefs.getBoolean("askedBackground", false) -> {
                    prefs.edit().putBoolean("askedBackground", true).apply()
                    toast("Choose \"Allow all the time\" so sharing resumes after updates, then switch on again")
                    ask.launch(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
                }
                else -> {
                    startForegroundService(service)
                    // asked once: without this, many phones close the app to save battery
                    val power = getSystemService(android.os.PowerManager::class.java)
                    if (!power.isIgnoringBatteryOptimizations(packageName) && !prefs.getBoolean("askedBattery", false)) {
                        prefs.edit().putBoolean("askedBattery", true).apply()
                        runCatching {
                            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                Uri.parse("package:$packageName")))
                        }
                    }
                }
            }
        }
    }

    /** Seconds spent per app for each of the last "span" days, and the app icons. */
    @Composable
    private fun usage(id: String?, span: Int): Pair<Map<String, Map<String, Long>>, Map<String, String>> {
        var daily by remember(id, span) { mutableStateOf<Map<String, Map<String, Long>>>(emptyMap()) }
        var icons by remember(id, span) { mutableStateOf<Map<String, String>>(emptyMap()) }
        DisposableEffect(id, span) {
            val from = LocalDate.now().minusDays(span - 1L).toString()
            val l = id?.let {
                user(it).collection("days").whereGreaterThanOrEqualTo(FieldPath.documentId(), from)
                    .addSnapshotListener { s, _ ->
                        val perDay = mutableMapOf<String, Map<String, Long>>()
                        s?.documents?.forEach { d ->
                            (d.get("icons") as? Map<*, *>)?.let { found ->
                                icons = found.entries.associate { e -> e.key.toString() to e.value.toString() }
                            }
                            (d.get("apps") as? Map<*, *>)?.let { apps ->
                                perDay[d.id] = apps.entries.associate { e -> e.key.toString() to (e.value as Number).toLong() }
                            }
                        }
                        daily = perDay
                    }
            }
            onDispose { l?.remove() }
        }
        return daily to icons
    }

    @Composable
    private fun partnerUsage(partnerId: String?, sharing: Boolean) = usage(if (sharing) partnerId else null, 90).first

    @Composable
    private fun Stats(mine: Map<String, Any>, partnerId: String?, partner: Map<String, Any>) {
        var showPartner by remember { mutableStateOf(true) }
        var days by remember { mutableIntStateOf(1) }
        val theirs = showPartner && partnerId != null
        val hidden = theirs && partner["sharing"] != true
        // at least 90 days, so that streaks and the week chart have enough to go on
        val (daily, icons) = usage(if (hidden) null else if (theirs) partnerId else uid, maxOf(days, 90))

        val today = LocalDate.now()
        val first = today.minusDays(days - 1L).toString()
        val sum = mutableMapOf<String, Long>()
        daily.filterKeys { it >= first }.values.forEach { apps ->
            apps.forEach { (app, secs) -> sum.merge(app, secs, Long::plus) }
        }

        StatsScreen(
            partnerName = if (partnerId != null) partner["name"] as? String ?: "Partner" else null,
            showPartner = showPartner,
            onShowPartner = { showPartner = it },
            days = days,
            onDays = { days = it },
            hidden = hidden,
            totals = sum.toList().sortedByDescending { it.second },
            icons = icons,
            streaks = appStreaks(daily, today),
            chart = Prefs.chart,
            trend = series(daily.mapValues { it.value.values.sum() }, maxOf(days, 7), today),
        )
    }
}
