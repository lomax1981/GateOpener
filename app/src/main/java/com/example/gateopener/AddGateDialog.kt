package com.example.gateopener

import android.annotation.SuppressLint
import android.location.Location
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.google.android.gms.location.LocationServices

@SuppressLint("MissingPermission")
@Composable
fun AddDialog(curLoc: Location?, onDismiss: () -> Unit, onSave: (Gate) -> Unit) {
    val ctx = LocalContext.current
    var name by remember { mutableStateOf("") }; var phone by remember { mutableStateOf("") }
    var lat by remember { mutableStateOf(curLoc?.latitude?.toString() ?: "") }; var lon by remember { mutableStateOf(curLoc?.longitude?.toString() ?: "") }
    var rad by remember { mutableStateOf("40") }; var delay by remember { mutableStateOf("3") }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text("Новый шлагбаум") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Название") }, singleLine = true)
                OutlinedTextField(phone, { phone = it }, label = { Text("Телефон (+7...)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(rad, { rad = it }, label = { Text("Радиус (м)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(delay, { delay = it }, label = { Text("Задержка (с)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f), singleLine = true)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(lat, { lat = it }, label = { Text("Широта") }, modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(lon, { lon = it }, label = { Text("Долгота") }, modifier = Modifier.weight(1f), singleLine = true)
                }
                FilledTonalButton(onClick = { LocationServices.getFusedLocationProviderClient(ctx).lastLocation.addOnSuccessListener { l -> if (l != null) { lat = l.latitude.toString(); lon = l.longitude.toString() } else Toast.makeText(ctx, "Включите GPS", Toast.LENGTH_SHORT).show() } }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Rounded.MyLocation, null); Spacer(Modifier.width(8.dp)); Text("Текущие координаты") }
            }
        },
        confirmButton = { Button(onClick = { val la = lat.replace(",", ".").toDoubleOrNull(); val lo = lon.replace(",", ".").toDoubleOrNull(); if (name.isBlank() || phone.isBlank() || la == null || lo == null) Toast.makeText(ctx, "Заполните поля", Toast.LENGTH_SHORT).show() else onSave(Gate(name = name, phone = phone, lat = la, lon = lo, radiusMeters = rad.toFloatOrNull() ?: 40f, delaySeconds = delay.toIntOrNull() ?: 3)) }) { Text("Сохранить") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } }
    )
}
