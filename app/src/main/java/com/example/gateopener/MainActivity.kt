package com.example.gateopener

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.google.android.gms.location.*

class MainActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        setContent {
            val ctx = LocalContext.current
            val dark = isSystemInDarkTheme()
            val scheme = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
            } else if (dark) darkColorScheme() else lightColorScheme()
            MaterialTheme(colorScheme = scheme) { Surface(Modifier.fillMaxSize()) { GateApp() } }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GateApp() {
    val ctx = LocalContext.current
    var gates by remember { mutableStateOf(GateStorage.getGates(ctx)) }
    var auto by remember { mutableStateOf(GateStorage.isServiceActive(ctx)) }
    var dialog by remember { mutableStateOf(false) }
    var curLoc by remember { mutableStateOf<Location?>(null) }
    var canOverlay by remember { mutableStateOf(Settings.canDrawOverlays(ctx)) }
    var hasBgGps by remember { mutableStateOf(Build.VERSION.SDK_INT < 29 || ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == 0) }

    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                canOverlay = Settings.canDrawOverlays(ctx)
                hasBgGps = Build.VERSION.SDK_INT < 29 || ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == 0
            }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
    LaunchedEffect(Unit) {
        val p = mutableListOf(Manifest.permission.CALL_PHONE, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) p.add(Manifest.permission.POST_NOTIFICATIONS)
        launcher.launch(p.toTypedArray())
    }

    DisposableEffect(Unit) {
        val cl = LocationServices.getFusedLocationProviderClient(ctx)
        val cb = object : LocationCallback() { override fun onLocationResult(r: LocationResult) { curLoc = r.lastLocation } }
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == 0) {
            cl.requestLocationUpdates(LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 2000L).build(), cb, Looper.getMainLooper())
        }
        onDispose { cl.removeLocationUpdates(cb) }
    }

    Scaffold(
        topBar = { CenterAlignedTopAppBar(title = { Text("Шлагбаум", fontWeight = FontWeight.Bold) }) },
        floatingActionButton = { ExtendedFloatingActionButton(onClick = { dialog = true }, icon = { Icon(Icons.Rounded.AddLocationAlt, null) }, text = { Text("Добавить въезд") }) }
    ) { pad ->
        Column(Modifier.padding(pad).padding(horizontal = 16.dp).fillMaxSize()) {
            if (!canOverlay || !hasBgGps) {
                Card(Modifier.fillMaxWidth().padding(bottom = 12.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Права для работы при выкл. экране:", fontWeight = FontWeight.Bold)
                        if (!canOverlay) FilledTonalButton(onClick = { ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}"))) }, modifier = Modifier.fillMaxWidth()) { Text("1. Разрешить поверх других окон") }
                        if (!hasBgGps) FilledTonalButton(onClick = { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))) }, modifier = Modifier.fillMaxWidth()) { Text("2. Геопозиция -> В любом режиме") }
                    }
                }
            }
            ElevatedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp), colors = CardDefaults.elevatedCardColors(containerColor = if (auto) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)) {
                Row(Modifier.padding(16.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text("Автооткрытие по GPS", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(if (auto) "Следит в фоне и при выкл. экране" else "Выключено", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = auto, onCheckedChange = {
                        auto = it; GateStorage.setServiceActive(ctx, it)
                        val i = Intent(ctx, LocationService::class.java)
                        if (it) { if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i) } else ctx.stopService(i)
                    })
                }
            }
            Spacer(Modifier.height(12.dp))
            if (gates.isEmpty()) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Нажмите «Добавить въезд» внизу.") }
            else LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 84.dp)) {
                items(gates, key = { it.id }) { g ->
                    val dist = curLoc?.distanceTo(Location("").apply { latitude = g.lat; longitude = g.lon })?.toInt()
                    ElevatedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
                        Column(Modifier.padding(14.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(g.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                                    Text("${g.phone} • ${if (dist != null) "$dist м" else "GPS..."}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                                }
                                IconButton(onClick = { gates = gates.filterNot { it.id == g.id }; GateStorage.saveGates(ctx, gates) }) { Icon(Icons.Rounded.DeleteOutline, null, tint = MaterialTheme.colorScheme.error) }
                            }
                            Text("Зона: ${g.radiusMeters.toInt()} м  •  Задержка: ${g.delaySeconds} сек", style = MaterialTheme.typography.bodySmall)
                            Spacer(Modifier.height(8.dp))
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Switch(checked = g.autoOpenEnabled, onCheckedChange = { en -> gates = gates.map { if (it.id == g.id) it.copy(autoOpenEnabled = en) else it }; GateStorage.saveGates(ctx, gates) })
                                    Spacer(Modifier.width(8.dp)); Text("Авто")
                                }
                                FilledTonalButton(onClick = { CallHelper.makeCall(ctx, g.phone) }) { Icon(Icons.Rounded.Call, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Открыть") }
                            }
                        }
                    }
                }
            }
        }
    }
    if (dialog) AddDialog(curLoc, { dialog = false }) { ng -> gates = gates + ng; GateStorage.saveGates(ctx, gates); dialog = false }
}

@SuppressLint("MissingPermission")
@Composable
fun AddDialog(curLoc: Location?, onDismiss: () -> Unit, onSave: (Gate) -> Unit) {
    val ctx = LocalContext.current
    var name by remember { mutableStateOf("") }; var phone by remember { mutableStateOf("") }
    var lat by remember { mutableStateOf(curLoc?.latitude?.toString() ?: "") }; var lon by remember { mutableStateOf(curLoc?.longitude?.toString() ?: "") }
    var rad by remember { mutableStateOf("40") }; var delay by remember { mutableStateOf("3") }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text("Новый шлагбаум") },
