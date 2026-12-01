package com.example.gateopener

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.os.*
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.google.android.gms.location.*

class MainActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        setContent { MaterialTheme(colorScheme = darkColorScheme()) { Surface(Modifier.fillMaxSize()) { GateApp() } } }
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

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
    LaunchedEffect(Unit) {
        val p = mutableListOf(Manifest.permission.CALL_PHONE, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) p.add(Manifest.permission.POST_NOTIFICATIONS)
        launcher.launch(p.toTypedArray())
    }

    DisposableEffect(Unit) {
        val cl = LocationServices.getFusedLocationProviderClient(ctx)
        val cb = object : LocationCallback() { override fun onLocationResult(r: LocationResult) { curLoc = r.lastLocation } }
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            cl.requestLocationUpdates(LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 3000L).build(), cb, Looper.getMainLooper())
        }
        onDispose { cl.removeLocationUpdates(cb) }
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Мои шлагбаумы", fontWeight = FontWeight.Bold) }) },
        floatingActionButton = { ExtendedFloatingActionButton(onClick = { dialog = true }, icon = { Icon(Icons.Default.Add, null) }, text = { Text("Добавить въезд") }) }
    ) { pad ->
        Column(Modifier.padding(pad).padding(horizontal = 16.dp).fillMaxSize()) {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = if (auto) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant), shape = RoundedCornerShape(16.dp)) {
                Row(Modifier.padding(16.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text("Автооткрытие по GPS", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(if (auto) "Активно: откроет при приближении" else "Выключено: только вручную", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = auto, onCheckedChange = {
                        auto = it; GateStorage.setServiceActive(ctx, it)
                        val i = Intent(ctx, LocationService::class.java)
                        if (it) { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(i) else ctx.startService(i) } else ctx.stopService(i)
                    })
                }
            }
            Spacer(Modifier.height(16.dp))
            if (gates.isEmpty()) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Нет шлагбаумов. Нажмите «Добавить въезд».") }
            else LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 80.dp)) {
                items(gates, key = { it.id }) { g ->
                    val dTxt = curLoc?.let { "${it.distanceTo(Location("").apply { latitude = g.lat; longitude = g.lon }).toInt()} м (зона ${g.radiusMeters.toInt()} м)" } ?: "Поиск GPS..."
                    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                        Column(Modifier.padding(16.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(g.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                                    Text(g.phone, color = MaterialTheme.colorScheme.primary)
                                    Text("Дистанция: $dTxt", style = MaterialTheme.typography.bodySmall)
                                }
                                IconButton(onClick = { gates = gates.filterNot { it.id == g.id }; GateStorage.saveGates(ctx, gates) }) { Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error) }
                            }
                            Spacer(Modifier.height(12.dp))
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = g.autoOpenEnabled, onCheckedChange = { en -> gates = gates.map { if (it.id == g.id) it.copy(autoOpenEnabled = en) else it }; GateStorage.saveGates(ctx, gates) })
                                    Text("Авто-GPS")
                                }
                                Button(onClick = { CallHelper.makeCall(ctx, g.phone) }, shape = RoundedCornerShape(12.dp)) {
                                    Icon(Icons.Default.Call, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Открыть сейчас")
                                }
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
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var lat by remember { mutableStateOf(curLoc?.latitude?.toString() ?: "") }
    var lon by remember { mutableStateOf(curLoc?.longitude?.toString() ?: "") }
    var rad by remember { mutableStateOf("40") }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text("Новый шлагбаум") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Название") }, singleLine = true)
                OutlinedTextField(phone, { phone = it }, label = { Text("Телефон (+7...)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), singleLine = true)
                OutlinedTextField(rad, { rad = it }, label = { Text("Радиус (метров)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(lat, { lat = it }, label = { Text("Широта") }, modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(lon, { lon = it }, label = { Text("Долгота") }, modifier = Modifier.weight(1f), singleLine = true)
                }
                OutlinedButton(onClick = {
                    LocationServices.getFusedLocationProviderClient(ctx).lastLocation.addOnSuccessListener { l ->
                        if (l != null) { lat = l.latitude.toString(); lon = l.longitude.toString() }
                        else Toast.makeText(ctx, "Включите GPS", Toast.LENGTH_SHORT).show()
                    }
                }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.MyLocation, null); Spacer(Modifier.width(8.dp)); Text("Взять текущие координаты") }
            }
        },
        confirmButton = {
            Button(onClick = {
                val la = lat.replace(",", ".").toDoubleOrNull(); val lo = lon.replace(",", ".").toDoubleOrNull(); val r = rad.toFloatOrNull() ?: 40f
                if (name.isBlank() || phone.isBlank() || la == null || lo == null) Toast.makeText(ctx, "Заполните все поля", Toast.LENGTH_SHORT).show()
                else onSave(Gate(name = name, phone = phone, lat = la, lon = lo, radiusMeters = r))
            }) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } }
    )
}
