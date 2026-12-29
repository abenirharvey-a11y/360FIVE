package com.twoofus.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentChange
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import org.webrtc.*
import org.webrtc.audio.AudioDeviceModule
import org.webrtc.audio.JavaAudioDeviceModule
import java.util.UUID

/*
 * Voice calls go phone to phone with WebRTC. Firestore only carries the set-up messages.
 * Some mobile networks block a direct connection. A TURN server (a relay) fixes that:
 * put its address, user name and password here.
 */
private const val TURN_URL = ""
private const val TURN_USER = ""
private const val TURN_PASSWORD = ""

private const val RING_MILLIS = 45_000L

/** What the call screen shows. */
object Call {
    var state by mutableStateOf<String?>(null) // calling, connecting, connected
    var since by mutableStateOf(0L)
    var muted by mutableStateOf(false)
    var speaker by mutableStateOf(false)
    var video by mutableStateOf(false)
    var cameraOn by mutableStateOf(true)
    var theirCamera by mutableStateOf(true)
    var frontCamera by mutableStateOf(true)
    var egl by mutableStateOf<EglBase?>(null)
    var mine by mutableStateOf<VideoTrack?>(null)
    var theirs by mutableStateOf<VideoTrack?>(null)
}

/** Holds the microphone and the connection for as long as a call lasts. */
class CallService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var device: AudioDeviceModule? = null
    private var factory: PeerConnectionFactory? = null
    private var connection: PeerConnection? = null
    private var source: AudioSource? = null
    private var track: AudioTrack? = null
    private var capturer: CameraVideoCapturer? = null
    private var helper: SurfaceTextureHelper? = null
    private var videoSource: VideoSource? = null
    private var callListener: ListenerRegistration? = null
    private var iceListener: ListenerRegistration? = null
    private var pair: DocumentReference? = null
    private var id = ""
    private var caller = false
    private var remoteSet = false
    private val waiting = mutableListOf<IceCandidate>()

    private val me get() = FirebaseAuth.getInstance().currentUser?.uid ?: ""
    private fun callDoc() = pair!!.collection("calls").document("current")

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            "start", "answer" -> {
                val code = intent.getStringExtra("code")
                if (connection != null || code == null) return START_NOT_STICKY
                pair = FirebaseFirestore.getInstance().collection("pairs").document(code)
                caller = intent.action == "start"
                id = if (caller) UUID.randomUUID().toString() else intent.getStringExtra("id") ?: ""
                Call.video = intent.getBooleanExtra("video", false)
                show(intent.getStringExtra("name") ?: "your partner")
                Call.state = if (caller) "calling" else "connecting"
                runCatching { open() }.onFailure { fail("Couldn't start the call: ${it.message}") }
            }
            "mute" -> {
                Call.muted = !Call.muted
                track?.setEnabled(!Call.muted)
            }
            "speaker" -> speaker(!Call.speaker)
            "camera" -> {
                Call.cameraOn = !Call.cameraOn
                Call.mine?.setEnabled(Call.cameraOn)
                // tell the other phone, so it can say the camera is off instead of showing black
                if (pair != null) callDoc().update("camera_$me", Call.cameraOn)
            }
            "flip" -> capturer?.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
                override fun onCameraSwitchDone(front: Boolean) { handler.post { Call.frontCamera = front } }
                override fun onCameraSwitchError(error: String?) {}
            })
            else -> finish(true)
        }
        return START_NOT_STICKY
    }

    private fun show(name: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.cancel(RING_ID)
        manager.createNotificationChannel(
            NotificationChannel("oncall", "Call in progress", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 3,
            Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val hangUp = PendingIntent.getService(this, 4,
            Intent(this, CallService::class.java).setAction("hangup"), PendingIntent.FLAG_IMMUTABLE)
        val note = NotificationCompat.Builder(this, "oncall")
            .setSmallIcon(android.R.drawable.ic_menu_call)
            .setContentTitle("Call with $name")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(0, "Hang up", hangUp)
            .build()
        val type = if (Build.VERSION.SDK_INT < 30) 0
            else if (Call.video) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            else ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        ServiceCompat.startForeground(this, 9, note, type)
    }

    private fun open() {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(applicationContext).createInitializationOptions())
        val audio = JavaAudioDeviceModule.builder(applicationContext).createAudioDeviceModule()
        device = audio
        val egl = EglBase.create()
        Call.egl = egl
        val made = PeerConnectionFactory.builder().setAudioDeviceModule(audio)
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory()
        factory = made

        val servers = mutableListOf(PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer())
        if (TURN_URL.isNotEmpty()) servers.add(PeerConnection.IceServer.builder(TURN_URL)
            .setUsername(TURN_USER).setPassword(TURN_PASSWORD).createIceServer())
        val config = PeerConnection.RTCConfiguration(servers)
        config.sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN

        val link = made.createPeerConnection(config, observer) ?: error("no connection")
        connection = link
        val input = made.createAudioSource(MediaConstraints())
        source = input
        val voice = made.createAudioTrack("voice", input)
        track = voice
        link.addTrack(voice, listOf("call"))
        if (Call.video) openCamera(made, link, egl)

        getSystemService(AudioManager::class.java).mode = AudioManager.MODE_IN_COMMUNICATION
        speaker(Call.video)
        watchCandidates()
        if (caller) offer() else answer()
        handler.postDelayed(giveUp, RING_MILLIS)
    }

    private fun openCamera(made: PeerConnectionFactory, link: PeerConnection, egl: EglBase) {
        val cameras = Camera2Enumerator(this)
        val name = cameras.deviceNames.firstOrNull { cameras.isFrontFacing(it) }
            ?: cameras.deviceNames.firstOrNull() ?: error("no camera")
        val camera = cameras.createCapturer(name, null)
        capturer = camera
        val texture = SurfaceTextureHelper.create("camera", egl.eglBaseContext)
        helper = texture
        val input = made.createVideoSource(false)
        videoSource = input
        camera.initialize(texture, applicationContext, input.capturerObserver)
        camera.startCapture(640, 480, 24)
        val picture = made.createVideoTrack("video", input)
        Call.mine = picture
        link.addTrack(picture, listOf("call"))
    }

    private val giveUp = Runnable { if (Call.state != "connected") fail(if (caller) "No answer" else "Couldn't connect") }

    private fun offer() {
        val link = connection ?: return
        link.createOffer(sdp { offer ->
            link.setLocalDescription(sdp {}, offer)
            callDoc().set(mapOf("id" to id, "from" to me, "state" to "ringing",
                "offer" to offer.description, "video" to Call.video, "camera_$me" to Call.cameraOn, "at" to System.currentTimeMillis()))
                .addOnSuccessListener { if (connection != null) watchCall() }
                .addOnFailureListener { fail("Couldn't call. Publish the new Firestore rules.") }
        }, MediaConstraints())
    }

    private fun answer() {
        callDoc().get().addOnSuccessListener { s ->
            val link = connection ?: return@addOnSuccessListener
            val offer = s.getString("offer")
            if (s.getString("id") != id || s.getString("state") != "ringing" || offer == null) {
                fail("That call has ended")
                return@addOnSuccessListener
            }
            link.setRemoteDescription(sdp(set = {
                remoteReady()
                link.createAnswer(sdp { reply ->
                    link.setLocalDescription(sdp {}, reply)
                    callDoc().update("state", "accepted", "answer", reply.description)
                    watchCall()
                }, MediaConstraints())
            }), SessionDescription(SessionDescription.Type.OFFER, offer))
        }.addOnFailureListener { fail(it.message ?: "Couldn't answer") }
    }

    /** Takes the answer when it comes, and notices when the other phone hangs up. */
    private fun watchCall() {
        callListener?.remove()
        callListener = callDoc().addSnapshotListener { s, _ ->
            if (s == null || !s.exists()) return@addSnapshotListener
            if (s.getString("id") != id || s.getString("state") == "ended") {
                if (!s.metadata.hasPendingWrites()) finish(false)
                return@addSnapshotListener
            }
            Call.theirCamera = s.data?.entries
                ?.firstOrNull { it.key.startsWith("camera_") && it.key != "camera_$me" }?.value as? Boolean ?: true
            val answer = s.getString("answer")
            if (caller && answer != null && !remoteSet) {
                remoteSet = true
                Call.state = "connecting"
                connection?.setRemoteDescription(sdp(set = { remoteReady() }),
                    SessionDescription(SessionDescription.Type.ANSWER, answer))
            }
        }
    }

    private fun watchCandidates() {
        iceListener = callDoc().collection("ice").whereEqualTo("call", id).addSnapshotListener { s, _ ->
            s?.documentChanges?.filter { it.type == DocumentChange.Type.ADDED }?.forEach {
                val d = it.document
                if (d.getString("from") == me) return@forEach
                val candidate = IceCandidate(d.getString("mid"), (d.getLong("line") ?: 0L).toInt(), d.getString("sdp"))
                if (waiting.isEmpty() && connection?.remoteDescription != null) connection?.addIceCandidate(candidate)
                else waiting.add(candidate)
            }
        }
    }

    private fun remoteReady() {
        remoteSet = true
        waiting.forEach { connection?.addIceCandidate(it) }
        waiting.clear()
    }

    private val observer = object : PeerConnection.Observer {
        override fun onIceCandidate(candidate: IceCandidate?) {
            val found = candidate ?: return
            handler.post {
                if (connection != null) callDoc().collection("ice").add(mapOf("call" to id, "from" to me,
                    "mid" to found.sdpMid, "line" to found.sdpMLineIndex, "sdp" to found.sdp))
            }
        }

        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
            handler.post {
                if (state == PeerConnection.IceConnectionState.CONNECTED && connection != null) {
                    if (Call.since == 0L) Call.since = System.currentTimeMillis()
                    Call.state = "connected"
                } else if (state == PeerConnection.IceConnectionState.FAILED) {
                    fail("The call couldn't connect on this network")
                }
            }
        }

        override fun onTrack(transceiver: RtpTransceiver?) {
            val found = transceiver?.receiver?.track() as? VideoTrack ?: return
            handler.post { if (connection != null) Call.theirs = found }
        }

        override fun onSignalingChange(state: PeerConnection.SignalingState?) {}
        override fun onIceConnectionReceivingChange(receiving: Boolean) {}
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {}
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}
        override fun onAddStream(stream: MediaStream?) {}
        override fun onRemoveStream(stream: MediaStream?) {}
        override fun onDataChannel(channel: DataChannel?) {}
        override fun onRenegotiationNeeded() {}
    }

    private fun sdp(set: () -> Unit = {}, created: (SessionDescription) -> Unit = {}) = object : SdpObserver {
        override fun onCreateSuccess(description: SessionDescription?) {
            handler.post { if (connection != null && description != null) created(description) }
        }

        override fun onSetSuccess() {
            handler.post { if (connection != null) set() }
        }

        override fun onCreateFailure(error: String?) {
            handler.post { fail("Call failed: $error") }
        }

        override fun onSetFailure(error: String?) {
            handler.post { fail("Call failed: $error") }
        }
    }

    @Suppress("DEPRECATION")
    private fun speaker(on: Boolean) {
        val audio = getSystemService(AudioManager::class.java)
        if (Build.VERSION.SDK_INT >= 31) {
            val wanted = if (on) AudioDeviceInfo.TYPE_BUILTIN_SPEAKER else AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
            val found = audio.availableCommunicationDevices.firstOrNull { it.type == wanted }
            if (on && found != null) audio.setCommunicationDevice(found) else audio.clearCommunicationDevice()
        } else audio.isSpeakerphoneOn = on
        Call.speaker = on
    }

    private fun fail(message: String) {
        if (Call.state == null) return
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        finish(true)
    }

    private fun finish(tellOther: Boolean) {
        val room = pair
        if (room != null && Call.state != null) {
            if (tellOther) callDoc().update("state", "ended")
            // the caller leaves a note of the call in the chat
            if (caller) {
                val kind = if (Call.video) "video" else "voice"
                val text = if (Call.since == 0L) "Missed $kind call"
                    else "${kind.replaceFirstChar { it.uppercase() }} call · ${callLength((System.currentTimeMillis() - Call.since) / 1000)}"
                room.collection("items").add(mapOf("from" to me, "type" to "call", "text" to text,
                    "at" to System.currentTimeMillis(), "seenBy" to listOf(me)))
            }
        }
        release()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun release() {
        handler.removeCallbacks(giveUp)
        callListener?.remove()
        iceListener?.remove()
        callListener = null
        iceListener = null
        if (device != null) {
            speaker(false)
            getSystemService(AudioManager::class.java).mode = AudioManager.MODE_NORMAL
        }
        runCatching { capturer?.stopCapture() }
        capturer?.dispose()
        capturer = null
        val picture = Call.mine
        Call.mine = null
        Call.theirs = null
        val link = connection
        connection = null
        link?.dispose()
        track?.dispose()
        source?.dispose()
        picture?.dispose()
        videoSource?.dispose()
        helper?.dispose()
        videoSource = null
        helper = null
        factory?.dispose()
        device?.release()
        Call.egl?.release()
        Call.egl = null
        track = null
        source = null
        factory = null
        device = null
        pair = null
        remoteSet = false
        waiting.clear()
        Call.state = null
        Call.since = 0L
        Call.muted = false
        Call.video = false
        Call.cameraOn = true
        Call.theirCamera = true
        Call.frontCamera = true
    }

    override fun onDestroy() {
        release()
        super.onDestroy()
    }

    companion object {
        const val RING_ID = 30

        fun send(context: Context, action: String) =
            context.startService(Intent(context, CallService::class.java).setAction(action))
    }
}
