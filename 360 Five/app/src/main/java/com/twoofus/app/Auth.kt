
package com.twoofus.app

import android.app.Activity
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.AutofillNode
import androidx.compose.ui.autofill.AutofillType
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalAutofill
import androidx.compose.ui.platform.LocalAutofillTree
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Login and sign-up. An old anonymous account is upgraded, so its pairing is kept. */
@Composable
fun AuthScreen(onSignedIn: () -> Unit) {
    val context = LocalContext.current
    val auth = FirebaseAuth.getInstance()
    val scope = rememberCoroutineScope()

    var creating by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    fun toast(text: String?) =
        Toast.makeText(context, text ?: "Something went wrong", Toast.LENGTH_LONG).show()

    fun fail(e: Exception) {
        busy = false
        toast(e.message)
    }

    fun finishGoogle() {
        val account = auth.currentUser ?: return
        val doc = FirebaseFirestore.getInstance()
            .collection("users")
            .document(account.uid)

        val first = account.displayName?.substringBefore(' ')

        doc.get().addOnCompleteListener { task ->
            if (task.isSuccessful &&
                task.result?.getString("name") == null &&
                first != null
            ) {
                doc.set(mapOf("name" to first), SetOptions.merge())
            }
            onSignedIn()
        }
    }

    fun google() {
        val id = context.resources.getIdentifier(
            "default_web_client_id",
            "string",
            context.packageName
        )

        if (id == 0) {
            return toast("Google sign-in isn't set up in Firebase yet")
        }

        busy = true

        scope.launch {
            try {
                val request = GetCredentialRequest.Builder()
                    .addCredentialOption(
                        GetSignInWithGoogleOption.Builder(
                            context.getString(id)
                        ).build()
                    )
                    .build()

                val found = CredentialManager.create(context)
                    .getCredential(context as Activity, request)
                    .credential

                if (found !is CustomCredential ||
                    found.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
                ) {
                    busy = false
                    toast("That isn't a Google account")
                    return@launch
                }

                val credential = GoogleAuthProvider.getCredential(
                    GoogleIdTokenCredential.createFrom(found.data).idToken,
                    null
                )

                val old = auth.currentUser

                if (old != null && old.isAnonymous) {
                    old.linkWithCredential(credential)
                        .addOnSuccessListener {
                            finishGoogle()
                        }
                        .addOnFailureListener { e ->
                            if (e is FirebaseAuthUserCollisionException) {
                                auth.signInWithCredential(
                                    e.updatedCredential ?: credential
                                )
                                    .addOnSuccessListener {
                                        finishGoogle()
                                    }
                                    .addOnFailureListener(::fail)
                            } else {
                                fail(e)
                            }
                        }
                } else {
                    auth.signInWithCredential(credential)
                        .addOnSuccessListener {
                            finishGoogle()
                        }
                        .addOnFailureListener(::fail)
                }

            } catch (e: GetCredentialCancellationException) {
                busy = false
            } catch (e: Exception) {
                fail(e)
            }
        }
    }

    if (creating) {
        BackHandler {
            creating = false
        }

        SignUpForm(busy) { form ->
            busy = true

            val old = auth.currentUser

            val task = if (old != null && old.isAnonymous) {
                old.linkWithCredential(
                    EmailAuthProvider.getCredential(
                        form.email,
                        form.password
                    )
                )
            } else {
                auth.createUserWithEmailAndPassword(
                    form.email,
                    form.password
                )
            }

            task.addOnSuccessListener { result ->
                result.user?.let {
                    FirebaseFirestore.getInstance()
                        .collection("users")
                        .document(it.uid)
                        .set(form.profile, SetOptions.merge())
                }
                onSignedIn()
            }.addOnFailureListener(::fail)
        }

        return
    }

    Box(Modifier.fillMaxSize()) {
        Wallpaper()

        Column(
            Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(20.dp)
        ) {
            Spacer(Modifier.height(310.dp))

            Card(
                Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                colors = CardDefaults.cardColors(
                    containerColor = Color(0xFFFFFAFB)
                ),
                elevation = CardDefaults.cardElevation(
                    defaultElevation = 8.dp
                )
            ) {
                Column(
                    Modifier.padding(22.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        "360 Five",
                        style = MaterialTheme.typography.headlineLarge
                    )

                    Text("Close, even when apart")

                    Field(
                        email,
                        { email = it },
                        "Email",
                        AutofillType.EmailAddress,
                        KeyboardType.Email,
                        hint = "you@example.com"
                    )

                    Field(
                        password,
                        { password = it },
                        "Password",
                        AutofillType.Password,
                        KeyboardType.Password,
                        true,
                        "Password"
                    )

                    TextButton(
                        onClick = {
                            if (email.isBlank()) {
                                toast("Type your email first")
                            } else {
                                auth.sendPasswordResetEmail(email.trim())
                                    .addOnSuccessListener {
                                        toast("If that email has an account, a reset link is on its way")
                                    }
                                    .addOnFailureListener {
                                        toast(it.message)
                                    }
                            }
                        },
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text("Forgot password? Email me a reset link")
                    }

                    Button(
                        enabled = !busy &&
                            email.isNotBlank() &&
                            password.isNotBlank(),
                        onClick = {
                            busy = true

                            auth.signInWithEmailAndPassword(
                                email.trim(),
                                password
                            )
                                .addOnSuccessListener {
                                    onSignedIn()
                                }
                                .addOnFailureListener(::fail)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Text(if (busy) "Please wait…" else "Log in")
                    }

                    OutlinedButton(
                        onClick = ::google,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Continue with Google")
                    }

                    TextButton(
                        onClick = { creating = true },
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    ) {
                        Text("Create account")
                    }
                }
            }
        }
    }
}

private class SignUp(
    val email: String,
    val password: String,
    val profile: Map<String, Any>
)

/** Sign-up form with Compose UI experimental API opt-in. */
@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalComposeUiApi::class
)
@Composable
private fun SignUpForm(
    busy: Boolean,
    onCreate: (SignUp) -> Unit
) {
    val context = LocalContext.current

    var first by remember { mutableStateOf("") }
    var last by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var birthday by remember { mutableStateOf<LocalDate?>(null) }
    var gender by remember { mutableStateOf("") }
    var photo by remember { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            photo = runCatching {
                shrink(context.contentResolver, uri)
            }.getOrNull()
        }
    }

    val missing = when {
        listOf(first, last, username, email).any { it.isBlank() } ->
            "Fill in your names and email"

        password.length < 6 ->
            "Use at least 6 characters for the password"

        password != again ->
            "The passwords don't match"

        birthday == null ->
            "Choose your date of birth"

        gender.isEmpty() ->
            "Choose your gender"

        photo == null ->
            "Add a profile picture"

        else -> null
    }

    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            "Create account",
            style = MaterialTheme.typography.headlineMedium
        )

        val face = remember(photo) {
            photo?.let { decode(it)?.asImageBitmap() }
        }

        val ring = MaterialTheme.colorScheme.primary

        Box(
            Modifier
                .align(Alignment.CenterHorizontally)
                .size(96.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer)
                .clickable {
                    picker.launch(
                        PickVisualMediaRequest(
                            ActivityResultContracts.PickVisualMedia.ImageOnly
                        )
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            if (face != null) {
                Image(
                    face,
                    null,
                    Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            } else {
                Canvas(Modifier.fillMaxSize()) {
                    drawCircle(
                        ring,
                        size.minDimension / 2 - 2.dp.toPx(),
                        style = Stroke(
                            2.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(
                                floatArrayOf(6.dp.toPx(), 5.dp.toPx())
                            )
                        )
                    )
                }

                Text("Add photo", color = ring)
            }
        }

        Field(
            first,
            { first = it.take(30) },
            "First Name",
            AutofillType.PersonFirstName
        )

        Field(
            last,
            { last = it.take(30) },
            "Last Name",
            AutofillType.PersonLastName
        )

        Field(
            username,
            { username = it.take(20) },
            "Username",
            AutofillType.NewUsername
        )

        Field(
            email,
            { email = it },
            "Email Address",
            AutofillType.EmailAddress,
            KeyboardType.Email
        )

        Field(
            password,
            { password = it },
            "Password",
            AutofillType.NewPassword,
            KeyboardType.Password,
            true
        )

        Field(
            again,
            { again = it },
            "Confirm Password",
            AutofillType.NewPassword,
            KeyboardType.Password,
            true
        )

        Text(
            "Date of Birth",
            style = MaterialTheme.typography.titleSmall
        )

        LineButton(
            birthday?.toString() ?: "Choose a date",
            Modifier.fillMaxWidth()
        ) {
            picking = true
        }

        Text(
            "Gender",
            style = MaterialTheme.typography.titleSmall
        )

        Box {
            LineButton(
                gender.ifEmpty { "Select" } + "  ▾",
                Modifier.fillMaxWidth()
            ) {
                choosing = true
            }

            DropdownMenu(
                choosing,
                { choosing = false }
            ) {
                listOf("Female", "Male", "Other").forEach { g ->
                    DropdownMenuItem(
                        { Text(g) },
                        {
                            gender = g
                            choosing = false
                        }
                    )
                }
            }
        }

        if (missing != null) {
            Text(
                missing,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Button(
            enabled = !busy && missing == null,
            onClick = {
                onCreate(
                    SignUp(
                        email.trim(),
                        password,
                        mapOf(
                            "name" to first.trim(),
                            "firstName" to first.trim(),
                            "lastName" to last.trim(),
                            "username" to username.trim(),
                            "birthday" to birthday.toString(),
                            "gender" to gender,
                            "photo" to photo!!
                        )
                    )
                )
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
        ) {
            Text(if (busy) "Please wait…" else "Sign up")
        }
    }

    if (picking) {
        val state = rememberDatePickerState()

        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        state.selectedDateMillis?.let {
                            val date = Instant.ofEpochMilli(it)
                                .atZone(ZoneOffset.UTC)
                                .toLocalDate()

                            if (!date.isAfter(LocalDate.now())) {
                                birthday = date
                            }
                        }

                        picking = false
                    }
                ) {
                    Text("OK")
                }
            }
        ) {
            DatePicker(state)
        }
    }
}

/** A text field that the phone's password manager can fill in. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun Field(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    type: AutofillType,
    keyboard: KeyboardType = KeyboardType.Text,
    secret: Boolean = false,
    hint: String = ""
) {
    val change by rememberUpdatedState(onChange)

    val node = remember {
        AutofillNode(
            autofillTypes = listOf(type),
            onFill = { change(it) }
        )
    }

    val autofill = LocalAutofill.current
    LocalAutofillTree.current += node

    Text(
        label,
        style = MaterialTheme.typography.titleSmall
    )

    OutlinedTextField(
        value,
        onChange,
        Modifier
            .fillMaxWidth()
            .onGloballyPositioned {
                node.boundingBox = it.boundsInWindow()
            }
            .onFocusChanged { state ->
                if (node.boundingBox != null) {
                    autofill?.run {
                        if (state.isFocused) {
                            requestAutofillForNode(node)
                        } else {
                            cancelAutofillForNode(node)
                        }
                    }
                }
            },
        placeholder = { Text(hint) },
        shape = RoundedCornerShape(14.dp),
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboard
        ),
        visualTransformation = if (secret) {
            PasswordVisualTransformation()
        } else {
            VisualTransformation.None
        }
    )
}

/** Sun, heart and waves, designed on a canvas 390 units wide. */
@Composable
private fun Wallpaper() {
    Canvas(Modifier.fillMaxSize()) {
        drawRect(Color(0xFFF9C9D4))

        val k = size.width / 390f
        val bottom = size.height / k

        scale(k, k, pivot = Offset.Zero) {
            drawCircle(
                Color(0xFFFFF0D9),
                55f,
                Offset(300f, 120f)
            )

            shape(
                "M75 154L46 127C36 112 45 100 58 100C66 100 72 104 75 110C78 104 84 100 92 100C105 100 114 112 104 127Z",
                Color(0xFFD96B8C)
            )

            shape(
                "M0 300C70 245 135 245 210 290S330 345 390 270V${bottom}H0Z",
                Color(0xFFF2A3B8)
            )

            shape(
                "M0 380C80 330 150 325 220 370S360 430 390 360V${bottom}H0Z",
                Color(0xFFD96B8C)
            )
        }
    }
}

private fun DrawScope.shape(
    d: String,
    color: Color
) = drawPath(
    PathParser().parsePathString(d).toPath(),
    color
)
