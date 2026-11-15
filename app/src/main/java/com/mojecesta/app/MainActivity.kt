package com.mojecesta.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.mojecesta.app.location.LocationHelper
import com.mojecesta.app.location.UserLocationInfo
import com.mojecesta.app.nlp.DestinationResolver
import com.mojecesta.app.nlp.ResolvedDestination
import com.mojecesta.app.route.HiddenWebViewScraper
import com.mojecesta.app.route.RouteResult
import com.mojecesta.app.route.TravelMode
import com.mojecesta.app.ui.theme.MojeCestaTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MojeCestaTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    MojeCestaScreen()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MojeCestaScreen() {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()

    val locationHelper = remember { LocationHelper(context) }
    val destinationResolver = remember { DestinationResolver(context) }
    val routeScraper = remember { HiddenWebViewScraper(context) }

    var locationInfo by remember { mutableStateOf<UserLocationInfo?>(null) }
    var locationStatus by remember { mutableStateOf("Zjišťuji aktuální polohu...") }

    var inputQuery by remember { mutableStateOf("") }
    var resolvedDest by remember { mutableStateOf<ResolvedDestination?>(null) }
    var selectedMode by remember { mutableStateOf(TravelMode.TRANSIT) }

    var transitRoute by remember { mutableStateOf<RouteResult?>(null) }
    var walkingRoute by remember { mutableStateOf<RouteResult?>(null) }
    var isLoadingRoute by remember { mutableStateOf(false) }

    var isListening by remember { mutableStateOf(false) }
    var showPlacesDialog by remember { mutableStateOf(false) }

    fun refreshLocation() {
        scope.launch {
            locationStatus = "Zaměřuji GPS polohu..."
            val info = locationHelper.getCurrentLocationInfo()
            if (info != null) {
                locationInfo = info
                locationStatus = if (info.city.isNotBlank()) {
                    "${info.city} (${info.streetAddress})"
                } else {
                    info.coordinatesString
                }
            } else {
                locationStatus = "Polohu se nepodařilo zjistit (zkontrolujte GPS)"
            }
        }
    }

    fun searchRoutes(rawText: String) {
        if (rawText.isBlank()) return
        focusManager.clearFocus()
        val city = locationInfo?.city ?: ""
        val resolved = destinationResolver.resolve(rawText, city)
        resolvedDest = resolved

        val origin = locationInfo?.coordinatesString ?: city.ifEmpty { "Moje poloha" }
        scope.launch {
            isLoadingRoute = true
            val transit = routeScraper.fetchRouteDetails(origin, resolved.resolvedQuery, TravelMode.TRANSIT)
            transitRoute = transit
            val walking = routeScraper.fetchRouteDetails(origin, resolved.resolvedQuery, TravelMode.WALKING)
            walkingRoute = walking
            isLoadingRoute = false
        }
    }

    val permissionsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        val locGranted = perms[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            perms[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (locGranted) {
            refreshLocation()
        } else {
            locationStatus = "Chybí oprávnění k poloze"
        }
    }

    LaunchedEffect(Unit) {
        val needed = arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.RECORD_AUDIO
        )
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            permissionsLauncher.launch(missing.toTypedArray())
        } else {
            refreshLocation()
        }
    }

    fun startVoiceRecognition() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            permissionsLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
            return
        }

        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            Toast.makeText(context, "Hlasové rozpoznávání není v zařízení dostupné", Toast.LENGTH_SHORT).show()
            return
        }

        val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "cs-CZ")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Kam chcete jet? (např. hlavní nádraží, centrum, domů)")
        }

        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                isListening = true
            }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                isListening = false
            }
            override fun onError(error: Int) {
                isListening = false
                recognizer.destroy()
            }
            override fun onResults(results: Bundle?) {
                isListening = false
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val spokenText = matches?.firstOrNull()
                if (!spokenText.isNullOrBlank()) {
                    inputQuery = spokenText
                    searchRoutes(spokenText)
                }
                recognizer.destroy()
            }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        recognizer.startListening(intent)
    }

    fun openGoogleMaps() {
        val target = resolvedDest?.resolvedQuery?.ifBlank { inputQuery } ?: inputQuery
        if (target.isBlank()) {
            Toast.makeText(context, "Nejprve zadejte cíl cesty", Toast.LENGTH_SHORT).show()
            return
        }

        val encodedDest = Uri.encode(target)
        val originParam = locationInfo?.let { "&origin=${Uri.encode(it.coordinatesString)}" } ?: ""
        val modeParam = if (selectedMode == TravelMode.TRANSIT) "transit" else "walking"

        val mapsUri = Uri.parse(
            "https://www.google.com/maps/dir/?api=1$originParam&destination=$encodedDest&travelmode=$modeParam"
        )
        val intent = Intent(Intent.ACTION_VIEW, mapsUri).apply {
            setPackage("com.google.android.apps.maps")
        }

        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            context.startActivity(Intent(Intent.ACTION_VIEW, mapsUri))
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Column(
            modifier = Modifier
                .weight(2f)
                .fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Moje cesta",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.MyLocation,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.secondary
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = locationStatus,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                IconButton(onClick = { refreshLocation() }) {
                    Icon(Icons.Default.Refresh, contentDescription = "Obnovit polohu")
                }
                IconButton(onClick = { showPlacesDialog = true }) {
                    Icon(Icons.Default.HomeWork, contentDescription = "Vlastní místa (Domů, Práce, Chata)")
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            OutlinedTextField(
                value = inputQuery,
                onValueChange = { inputQuery = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                placeholder = { Text("Kam jedete? (např. hlavní nádraží, centrum, domů)") },
                leadingIcon = {
                    Icon(Icons.Default.Search, contentDescription = null)
                },
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (inputQuery.isNotEmpty()) {
                            IconButton(onClick = {
                                inputQuery = ""
                                resolvedDest = null
                                transitRoute = null
                                walkingRoute = null
                            }) {
                                Icon(Icons.Default.Clear, contentDescription = "Smazat")
                            }
                        }
                        FilledIconButton(
                            onClick = { startVoiceRecognition() },
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = if (isListening) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.primary
                            ),
                            modifier = Modifier.padding(end = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Mic,
                                contentDescription = "Hlasové zadání",
                                tint = Color.White
                            )
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { searchRoutes(inputQuery) })
            )

            resolvedDest?.let { res ->
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Psychology,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.tertiary
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = buildString {
                            append("Cíl: ${res.resolvedQuery}")
                            res.matchedCategory?.let { append(" ($it)") }
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.tertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                TravelMode.entries.forEachIndexed { index, mode ->
                    SegmentedButton(
                        selected = selectedMode == mode,
                        onClick = { selectedMode = mode },
                        shape = SegmentedButtonDefaults.itemShape(
                            index = index,
                            count = TravelMode.entries.size
                        ),
                        icon = {
                            Icon(
                                imageVector = if (mode == TravelMode.TRANSIT)
                                    Icons.Default.DirectionsTransit
                                else
                                    Icons.AutoMirrored.Filled.DirectionsWalk,
                                contentDescription = null
                            )
                        }
                    ) {
                        Text(
                            text = mode.label,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            val activeRoute = if (selectedMode == TravelMode.TRANSIT) transitRoute else walkingRoute

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                if (isLoadingRoute) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator()
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Vyhledávám spoje MHD a pěší kroky...",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                } else if (activeRoute == null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Zadejte cíl textem nebo mikrofonem (např. „hlavní nádraží“, „centrum“, „nemocnice“ nebo „domů“).",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    Column(modifier = Modifier.fillMaxSize().padding(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (selectedMode == TravelMode.TRANSIT)
                                    "Podrobný rozpis MHD / vlaků"
                                else
                                    "Podrobný popis pěší trasy",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            if (activeRoute.totalDuration.isNotBlank()) {
                                AssistChip(
                                    onClick = {},
                                    label = {
                                        Text(
                                            text = listOf(activeRoute.totalDuration, activeRoute.totalDistance)
                                                .filter { it.isNotBlank() }
                                                .joinToString(" • ")
                                        )
                                    }
                                )
                            }
                        }

                        HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))

                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            itemsIndexed(activeRoute.steps) { idx, step ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(26.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primaryContainer),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "${idx + 1}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            step.badge?.let { badgeText ->
                                                Surface(
                                                    color = MaterialTheme.colorScheme.tertiary,
                                                    shape = RoundedCornerShape(6.dp),
                                                    modifier = Modifier.padding(end = 6.dp)
                                                ) {
                                                    Text(
                                                        text = badgeText,
                                                        color = Color.White,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }
                                            Text(
                                                text = step.title,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                        if (step.detail.isNotBlank()) {
                                            Text(
                                                text = step.detail,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Card(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clickable { openGoogleMaps() },
            shape = RoundedCornerShape(20.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                Color(0xFF0F4C81),
                                Color(0xFF1B7A6E)
                            )
                        )
                    )
                    .padding(18.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Map,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(32.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(
                                    text = "Otevřít trasu v Google Mapách",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                                Text(
                                    text = "Režim: ${selectedMode.label}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White.copy(alpha = 0.85f)
                                )
                            }
                        }
                        Icon(
                            imageVector = Icons.Default.OpenInNew,
                            contentDescription = null,
                            tint = Color.White
                        )
                    }

                    Surface(
                        color = Color.White.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Place,
                                contentDescription = null,
                                tint = Color(0xFFFFB74D)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = resolvedDest?.resolvedQuery?.ifBlank { "Zadejte cíl výše..." }
                                    ?: "Klepnutím spustíte živou mapu a navigaci",
                                color = Color.White,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }

    if (showPlacesDialog) {
        var homeAddr by remember { mutableStateOf(destinationResolver.getCustomPlace("domů")) }
        var workAddr by remember { mutableStateOf(destinationResolver.getCustomPlace("práce")) }
        var cottageAddr by remember { mutableStateOf(destinationResolver.getCustomPlace("chata")) }

        AlertDialog(
            onDismissRequest = { showPlacesDialog = false },
            title = { Text("Vlastní rychlá místa") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Po uložení stačí říct nebo napsat „domů“, „práce“ nebo „chata“.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = homeAddr,
                        onValueChange = { homeAddr = it },
                        label = { Text("Domů (přesná adresa)") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = workAddr,
                        onValueChange = { workAddr = it },
                        label = { Text("Práce (přesná adresa)") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = cottageAddr,
                        onValueChange = { cottageAddr = it },
                        label = { Text("Chata (přesná adresa)") },
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    destinationResolver.saveCustomPlace("domů", homeAddr)
                    destinationResolver.saveCustomPlace("práce", workAddr)
                    destinationResolver.saveCustomPlace("chata", cottageAddr)
                    showPlacesDialog = false
                    Toast.makeText(context, "Vlastní místa uložena", Toast.LENGTH_SHORT).show()
                }) {
                    Text("Uložit")
                }
            },
            dismissButton = {
                TextButton(onClick = { showPlacesDialog = false }) {
                    Text("Zrušit")
                }
            }
        )
    }
}
