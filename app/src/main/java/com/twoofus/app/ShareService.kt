package com.twoofus.app

import android.annotation.SuppressLint
import android.app.*
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.os.BatteryManager
import com.google.firebase.firestore.ListenerRegistration
import android.util.Base64
import androidx.core.graphics.drawable.toBitmap
import java.io.ByteArrayOutputStream
import android.os.*
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.google.android.gms.location.*
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import java.time.LocalDate

private const val TICK_SECONDS = 30L

/** Runs only while the owner of this phone has sharing turned on, with a notification showing. */
class ShareService : Service() {
    companion object {
        /** True while this process is really sharing, whatever the saved switch says. */
        var running = false
            private set
    }

    // report at once when the screen goes on or off, without waiting for the timer
    private val screen = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            upload()
        }
    }
    private val handler = Handler(Looper.getMainLooper())
    private val location by lazy { LocationServices.getFusedLocationProviderClient(this) }
    private var startedAt = 0L
    private var here: String? = null
    private var knownPlaces: Map<String, Pair<Double, Double>>? = null
    private var lastTick = 0L
    private var lastUpload = 0L
    private var offSince = 0L

    // a sleeping phone stops the 30-second timer, so an alarm wakes it now and then
    private fun beatIntent() = PendingIntent.getService(this, 6,
        Intent(this, ShareService::class.java).setAction("beat"), PendingIntent.FLAG_IMMUTABLE)

    private fun scheduleBeat() = getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(
        AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 10 * 60_000L, beatIntent())
    private val sentIcons = mutableSetOf<String>()
    private var pairListener: ListenerRegistration? = null
    private var partnerListener: ListenerRegistration? = null
    private var itemListener: ListenerRegistration? = null
    private var photoListener: ListenerRegistration? = null
    private var ringListener: ListenerRegistration? = null
    private var pairData: Map<String, Any> = emptyMap()
    private var partnerData: Map<String, Any> = emptyMap()
    private var lastTrail: Pair<Double, Double>? = null
    private var fast = false

    private val activities by lazy { ActivityRecognition.getClient(this) }
    private fun activityIntent() = PendingIntent.getService(this, 2,
        Intent(this, ShareService::class.java).setAction("motion"),
        PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0))

    private fun canDetect() =
        checkSelfPermission(android.Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED

    private fun me() = FirebaseAuth.getInstance().currentUser?.uid
        ?.let { FirebaseFirestore.getInstance().collection("users").document(it) }

    private val onLocation = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val spot = result.lastLocation ?: return
            me()?.set(mapOf("lat" to spot.latitude, "lng" to spot.longitude), SetOptions.merge())
            if (System.currentTimeMillis() - lastUpload >= TICK_SECONDS * 1000) upload()
            if (!canDetect() && spot.hasSpeed()) setMotion(motionFromSpeed(spot.speed))
            // a rough fix could report leaving a place while the phone hasn't moved
            if (spot.hasAccuracy() && spot.accuracy <= 100f) checkPlaces(spot.latitude, spot.longitude)
            // after the place check, so the point carries the right place name
            record(spot)
        }
    }

    /** Adds to today's path, once I have moved far enough for it to mean something. */
    private fun record(spot: android.location.Location) {
        if (!spot.hasAccuracy() || spot.accuracy > 60f) return
        val last = lastTrail
        if (last != null && metres(last.first, last.second, spot.latitude, spot.longitude) < 50) return
        val point = mapOf("t" to System.currentTimeMillis(), "lat" to spot.latitude, "lng" to spot.longitude,
            "start" to (last == null), "place" to (here ?: ""))
        me()?.collection("trails")?.document(LocalDate.now().toString())
            ?.set(mapOf("points" to FieldValue.arrayUnion(point)), SetOptions.merge())
        lastTrail = spot.latitude to spot.longitude
    }

    private fun setMotion(motion: String) {
        me()?.set(mapOf("motion" to motion), SetOptions.merge())
        // precise, frequent fixes only while moving, to save battery
        val moving = motion != "still"
        if (moving != fast) {
            fast = moving
            requestLocation()
        }
    }

    @SuppressLint("MissingPermission")
    private fun requestLocation() {
        location.removeLocationUpdates(onLocation)
        val request = if (fast) LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 20_000L)
            else LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, 60_000L)
        location.requestLocationUpdates(request.build(), onLocation, Looper.getMainLooper())
    }

    private fun onActivity(intent: Intent) {
        val found = ActivityRecognitionResult.extractResult(intent)?.mostProbableActivity ?: return
        if (found.confidence < 50) return
        setMotion(when (found.type) {
            DetectedActivity.IN_VEHICLE -> "driving"
            DetectedActivity.ON_BICYCLE -> "cycling"
            DetectedActivity.RUNNING -> "running"
            DetectedActivity.WALKING, DetectedActivity.ON_FOOT -> "walking"
            DetectedActivity.STILL -> "still"
            else -> return
        })
    }

    private fun checkPlaces(lat: Double, lng: Double) {
        val doc = me() ?: return
        val places = Places.all(this)
        val distances = places.mapValues { (_, at) ->
            val out = FloatArray(1)
            android.location.Location.distanceBetween(lat, lng, at.first, at.second, out)
            out[0]
        }
        // arrive within 150 m, but only leave beyond 250 m, so the edge doesn't flicker
        val stayed = here?.takeIf { (distances[it] ?: Float.MAX_VALUE) <= 250f }
        val now = stayed ?: distances.filterValues { it <= 150f }.minByOrNull { it.value }?.key
        // the first fix, or an edited list of places, is not an arrival
        val silent = places != knownPlaces
        knownPlaces = places
        val before = here
        here = now
        if (silent) {
            doc.set(mapOf("place" to (now ?: FieldValue.delete())), SetOptions.merge())
        } else if (now != before) {
            doc.set(mapOf(
                "place" to (now ?: FieldValue.delete()),
                "placeEvent" to mapOf(
                    "place" to (now ?: before),
                    "type" to if (now != null) "arrived" else "left",
                    "at" to System.currentTimeMillis()),
            ), SetOptions.merge())
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            upload()
            remindDates()
            handler.postDelayed(this, TICK_SECONDS * 1000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("MissingPermission")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") {
            stopSharing()
            return START_NOT_STICKY
        }
        val wanted = getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("sharingOn", false)
        if (intent?.action == "beat") {
            if (startedAt != 0L) {
                upload()
                scheduleBeat()
                return START_STICKY
            }
            // the phone closed the app: carry on below and start sharing again
            if (!wanted) {
                stopSelf()
                return START_NOT_STICKY
            }
        }
        if (intent?.action == "motion") {
            if (startedAt != 0L) onActivity(intent)
            else {
                // left over from before a restart
                runCatching { activities.removeActivityUpdates(activityIntent()) }
                stopSelf()
                return START_NOT_STICKY
            }
            return START_STICKY
        }
        if (startedAt != 0L) return START_STICKY
        startedAt = System.currentTimeMillis()

        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("share", "Sharing status", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 0,
            Intent(this, ShareService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        val note = NotificationCompat.Builder(this, "share")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("360 Five is sharing")
            .setContentText("Your partner can see your location and apps.")
            .setOngoing(true)
            .addAction(0, "Stop sharing", stop)
            .build()
        // Android may refuse a restart from the background; opening the app starts it again
        val shown = runCatching {
            ServiceCompat.startForeground(this, 1, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        }.isSuccess
        if (!shown) {
            startedAt = 0L
            if (wanted) {
                showPaused(this)
                scheduleBeat() // try again later
            }
            stopSelf()
            return START_NOT_STICKY
        }
        running = true
        getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putBoolean("sharingOn", true).apply()
        getSystemService(NotificationManager::class.java).cancel(91)
        scheduleBeat()
        registerReceiver(screen, android.content.IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        })

        me()?.set(mapOf("sharing" to true), SetOptions.merge())
        fast = false
        lastTrail = null
        requestLocation()
        if (canDetect()) activities.requestActivityUpdates(20_000L, activityIntent())
        handler.post(tick)
        watchPartner()
        return START_STICKY
    }

    private fun upload() {
        val doc = me() ?: return
        val now = System.currentTimeMillis()
        lastUpload = now
        val screenOn = getSystemService(PowerManager::class.java).isInteractive
        offSince = if (screenOn) 0L else if (offSince == 0L) now else offSince
        val current = if (screenOn) currentApp(now) else null
        val name = current?.let { label(it.first) }
        // "since" never goes back before sharing was switched on, so paused time stays private
        val battery = getSystemService(BatteryManager::class.java)
        doc.set(mapOf(
            "battery" to battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY),
            "charging" to battery.isCharging,
            "app" to name,
            "since" to current?.let { maxOf(it.second, startedAt) },
            "updated" to now,
            "offSince" to if (screenOn) null else offSince,
        ), SetOptions.merge())

        val seconds = if (lastTick == 0L) 0L else minOf((now - lastTick) / 1000, TICK_SECONDS * 2)
        // time with the screen off is never counted towards the next app
        lastTick = if (screenOn) now else 0L
        if (name != null && seconds > 0) {
            // each app's icon is sent once, so the partner's phone can show it
            if (name !in sentIcons) icon(current.first)?.let {
                sentIcons.add(name)
                doc.collection("days").document("icons")
                    .set(mapOf("icons" to mapOf(name to it)), SetOptions.merge())
            }
            doc.collection("days").document(LocalDate.now().toString())
                .set(mapOf("apps" to mapOf(name to FieldValue.increment(seconds))), SetOptions.merge())
        }
    }

    /** Package on screen and the time it was opened, or null if the screen is off. */
    private fun currentApp(now: Long): Pair<String, Long>? {
        val usage = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val events = usage.queryEvents(now - 6 * 60 * 60 * 1000, now)
        val e = UsageEvents.Event()
        var app: String? = null
        var since = 0L
        var screenOn = true
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            when (e.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> if (e.packageName != app) {
                    app = e.packageName
                    since = e.timeStamp
                }
                UsageEvents.Event.SCREEN_NON_INTERACTIVE -> screenOn = false
                UsageEvents.Event.SCREEN_INTERACTIVE -> {
                    screenOn = true
                    since = e.timeStamp
                }
            }
        }
        val found = app ?: return null
        return if (screenOn) found to since else null
    }

    private fun label(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) {
        // no readable name: show the last part of the package name instead
        pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
    }

    private fun icon(pkg: String): String? = try {
        val out = ByteArrayOutputStream()
        @Suppress("DEPRECATION")
        packageManager.getApplicationIcon(pkg).toBitmap(48, 48).compress(Bitmap.CompressFormat.WEBP, 80, out)
        Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    } catch (e: Exception) {
        null
    }

    /** Notifies this phone when the partner checks in or sends an SOS. */
    private fun watchPartner() {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        val db = FirebaseFirestore.getInstance()
        me()?.get()?.addOnSuccessListener { mine ->
            val code = mine.getString("pair") ?: return@addOnSuccessListener
            if (startedAt == 0L) return@addOnSuccessListener
            pairListener?.remove()
            val pairRef = db.collection("pairs").document(code)
            pairListener = pairRef.addSnapshotListener { pair, _ ->
                pairData = pair?.data ?: emptyMap()
                val partner = (pair?.get("members") as? List<*>)?.filterIsInstance<String>()
                    ?.firstOrNull { it != uid } ?: return@addSnapshotListener
                partnerListener?.remove()
                partnerListener = db.collection("users").document(partner).addSnapshotListener { s, _ ->
                    s?.data?.let {
                        partnerData = it
                        showAlert(it)
                        showPlace(it)
                        showBattery(it)
                    }
                }
            }
            itemListener?.remove()
            itemListener = pairRef.collection("items").orderBy("at", Query.Direction.DESCENDING).limit(20)
                .addSnapshotListener { s, _ ->
                    s?.let { found -> showItems(uid, found.documents.map { Item.of(it.id, it.data ?: emptyMap()) }) }
                }
            photoListener?.remove()
            photoListener = pairRef.collection("photos").orderBy("at", Query.Direction.DESCENDING).limit(1)
                .addSnapshotListener { s, _ ->
                    s?.documents?.firstOrNull()?.let { showPing(uid, Ping.of(it.id, it.data ?: emptyMap())) }
                }
            ringListener?.remove()
            ringListener = pairRef.collection("calls").document("current").addSnapshotListener { s, _ ->
                val fresh = System.currentTimeMillis() - (s?.getLong("at") ?: 0L) < 45_000
                if (s?.getString("state") == "ringing" && s.getString("from") != uid && fresh) ring()
                else getSystemService(NotificationManager::class.java).cancel(CallService.RING_ID)
            }
        }
    }

    /** Rings like a phone call until it is answered, ended or 45 seconds pass. */
    private fun ring() {
        if (!Prefs.isOn(this, "all") || Call.state != null) return
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel("calls", "Incoming calls", NotificationManager.IMPORTANCE_HIGH)
        channel.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).build())
        channel.enableVibration(true)
        manager.createNotificationChannel(channel)
        val open = PendingIntent.getActivity(this, 5,
            Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val who = partnerData["name"] as? String ?: "Your partner"
        val note = NotificationCompat.Builder(this, "calls")
            .setSmallIcon(android.R.drawable.ic_menu_call)
            .setContentTitle("$who is calling")
            .setContentText("Tap to answer")
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setContentIntent(open)
            .setFullScreenIntent(open, true)
            .setTimeoutAfter(45_000)
            .setOngoing(true)
            .build()
        note.flags = note.flags or Notification.FLAG_INSISTENT
        manager.notify(CallService.RING_ID, note)
    }

    private fun showPing(uid: String, ping: Ping) {
        val seen = getSharedPreferences("alerts", Context.MODE_PRIVATE)
        if (ping.from == uid || uid in ping.seenBy || ping.at <= seen.getLong("lastPing", 0L) ||
            System.currentTimeMillis() - ping.at > 12 * ALERT_MILLIS) return
        seen.edit().putLong("lastPing", ping.at).apply()
        val who = partnerData["name"] as? String ?: "Your partner"
        showNote(this, "ping", 7, "$who sent a Quick Ping", "Open the app to see the photo.")
    }

    /** Once each time the partner's battery drops to 15%. */
    private fun showBattery(partner: Map<String, Any>) {
        val level = partner["battery"] as? Long ?: return
        val seen = getSharedPreferences("alerts", Context.MODE_PRIVATE)
        if (level > 20 || partner["charging"] == true) seen.edit().putBoolean("lowSent", false).apply()
        else if (level <= 15 && !seen.getBoolean("lowSent", false)) {
            seen.edit().putBoolean("lowSent", true).apply()
            val who = partner["name"] as? String ?: "Your partner"
            showNote(this, "battery", 8, "$who's battery is low", "$level% left")
        }
    }

    /** Notifies about new messages, hearts and songs. */
    private fun showItems(uid: String, items: List<Item>) {
        val seen = getSharedPreferences("alerts", Context.MODE_PRIVATE)
        val last = seen.getLong("lastItem", 0L)
        val fresh = items.filter {
            it.from != uid && it.at > last && uid !in it.seenBy && System.currentTimeMillis() - it.at <= 12 * ALERT_MILLIS
        }.sortedBy { it.at }
        if (fresh.isEmpty()) return
        seen.edit().putLong("lastItem", fresh.last().at).apply()
        val who = partnerData["name"] as? String ?: "Your partner"
        fresh.forEach {
            when (it.type) {
                "heart" -> showNote(this, "love", 5, "$who sent you a heart ❤️")
                "song" -> showNote(this, "love", 6, "$who shared a song", it.text)
                "call" -> if (it.text.startsWith("Missed")) showNote(this, "chat", 9, "Missed call from $who")
                else -> showNote(this, "chat", 4, who, it.text)
            }
        }
    }

    /** Once a day, a reminder for anything that is today or tomorrow. */
    private fun remindDates() {
        if (partnerData.isEmpty()) return
        val today = LocalDate.now()
        val seen = getSharedPreferences("alerts", Context.MODE_PRIVATE)
        if (seen.getString("dates", null) == today.toString()) return
        seen.edit().putString("dates", today.toString()).apply()

        val who = partnerData["name"] as? String ?: "Your partner"
        val coming = mutableListOf<Pair<String, LocalDate>>()
        parseDate(pairData["anniversary"] as? String)?.let {
            val yearly = nextYearly(it, maxOf(today, it.plusDays(1)))
            val monthly = nextMonthly(it, today)
            if (monthly == yearly) coming.add("Your anniversary" to yearly)
            else coming.add("Your monthsary" to monthly)
        }
        parseDate(partnerData["birthday"] as? String)?.let { coming.add("$who's birthday" to nextYearly(it, today)) }
        coming.forEachIndexed { i, (what, date) ->
            val left = daysUntil(date, today)
            if (left <= 1) showNote(this, "dates", 20 + i, "$what is ${if (left == 0L) "today 🎉" else "tomorrow"}")
        }
    }

    private fun showAlert(partner: Map<String, Any>) {
        val alert = partner["alert"] as? Map<*, *> ?: return
        val at = alert["at"] as? Long ?: return
        val seen = getSharedPreferences("alerts", Context.MODE_PRIVATE)
        if (at <= seen.getLong("last", 0L) || System.currentTimeMillis() - at > ALERT_MILLIS) return
        seen.edit().putLong("last", at).apply()

        val sos = alert["type"] == "sos"
        val who = partner["name"] as? String ?: "Your partner"
        showNote(this, if (sos) "sos" else "checkin", 2, if (sos) "SOS from $who" else "$who checked in",
            if (sos) "Open the app to see where they are." else "I'm okay.")
    }

    private fun showPlace(partner: Map<String, Any>) {
        val event = partner["placeEvent"] as? Map<*, *> ?: return
        val at = event["at"] as? Long ?: return
        val seen = getSharedPreferences("alerts", Context.MODE_PRIVATE)
        if (at <= seen.getLong("lastPlace", 0L) || System.currentTimeMillis() - at > ALERT_MILLIS) return
        seen.edit().putLong("lastPlace", at).apply()

        val who = partner["name"] as? String ?: "Your partner"
        val verb = if (event["type"] == "arrived") "arrived at" else "left"
        showNote(this, "place", 3, "$who $verb ${event["place"]}")
    }

    private fun stopWatching() {
        pairListener?.remove()
        partnerListener?.remove()
        itemListener?.remove()
        photoListener?.remove()
        ringListener?.remove()
        ringListener = null
        itemListener = null
        photoListener = null
        pairData = emptyMap()
        partnerData = emptyMap()
        pairListener = null
        partnerListener = null
    }

    private fun markStopped() {
        if (running) runCatching { unregisterReceiver(screen) }
        running = false
    }

    private fun stopSharing() {
        getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putBoolean("sharingOn", false).apply()
        markStopped()
        // only switching off cancels the wake-up alarm, so it can revive a closed app
        getSystemService(AlarmManager::class.java).cancel(beatIntent())
        getSystemService(NotificationManager::class.java).cancel(91)
        stopWatching()
        handler.removeCallbacks(tick)
        location.removeLocationUpdates(onLocation)
        if (canDetect()) activities.removeActivityUpdates(activityIntent())
        // erase the live details so the partner can't see the last position
        me()?.set(mapOf(
            "sharing" to false,
            "lat" to FieldValue.delete(), "lng" to FieldValue.delete(),
            "app" to FieldValue.delete(), "since" to FieldValue.delete(),
            "battery" to FieldValue.delete(), "charging" to FieldValue.delete(),
            "alert" to FieldValue.delete(),
            "place" to FieldValue.delete(), "placeEvent" to FieldValue.delete(),
            "motion" to FieldValue.delete(), "offSince" to FieldValue.delete(),
        ), SetOptions.merge())
        startedAt = 0L
        here = null
        knownPlaces = null
        lastTick = 0L
        offSince = 0L
        sentIcons.clear()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        markStopped()
        stopWatching()
        handler.removeCallbacks(tick)
        location.removeLocationUpdates(onLocation)
        super.onDestroy()
    }
}
