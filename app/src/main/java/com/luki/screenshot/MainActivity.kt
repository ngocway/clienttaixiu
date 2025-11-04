package com.luki.screenshot

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.luki.screenshot.ui.theme.ScreenShotTheme

class MainActivity : ComponentActivity() {
    private val TAG = "MainActivity"
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ScreenShotTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    MainScreen(modifier = Modifier.padding(innerPadding))
                }
            }
        }
    }
}

@Composable
fun MainScreen(modifier: Modifier = Modifier) {
    val TAG = "MainScreen"
    val context = LocalContext.current
    val sharedPreferences = remember { context.getSharedPreferences("screenshot_prefs", Context.MODE_PRIVATE) }

    var serverUrl by remember { mutableStateOf(sharedPreferences.getString("SERVER_URL", "") ?: "") }
    var fieldName by remember { mutableStateOf(sharedPreferences.getString("FIELD_NAME", "screenshot") ?: "screenshot") }
    var authHeaderName by remember { mutableStateOf(sharedPreferences.getString("AUTH_HEADER_NAME", "") ?: "") }
    var authHeaderValue by remember { mutableStateOf(sharedPreferences.getString("AUTH_HEADER_VALUE", "") ?: "") }
    var intervalSeconds by remember { mutableStateOf(sharedPreferences.getString("INTERVAL_SECONDS", "10") ?: "10") }

    val mediaProjectionManager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager

    val startMediaProjection = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
        onResult = { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                Log.d(TAG, "Media Projection permission granted. Starting service.")
                val intent = Intent(context, ScreenshotService::class.java).apply {
                    putExtra("SERVER_URL", serverUrl)
                    putExtra("FIELD_NAME", fieldName)
                    putExtra("AUTH_HEADER_NAME", authHeaderName)
                    putExtra("AUTH_HEADER_VALUE", authHeaderValue)
                    putExtra("INTERVAL_SECONDS", intervalSeconds.toLongOrNull() ?: 10L)
                    putExtra("RESULT_CODE", result.resultCode)
                    putExtra("DATA", result.data)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } else {
                Log.w(TAG, "Media Projection permission denied.")
            }
        }
    )

    val requestNotificationPermission = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { isGranted ->
            if (isGranted) {
                startMediaProjection.launch(mediaProjectionManager.createScreenCaptureIntent())
            } else {
                Toast.makeText(context, "Notification permission is required.", Toast.LENGTH_LONG).show()
            }
        }
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        OutlinedTextField(
            value = serverUrl,
            onValueChange = { serverUrl = it },
            label = { Text("Server POST URL") },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = fieldName,
            onValueChange = { fieldName = it },
            label = { Text("File Field Name") },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = authHeaderName,
            onValueChange = { authHeaderName = it },
            label = { Text("Auth Header Name (Optional)") },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = authHeaderValue,
            onValueChange = { authHeaderValue = it },
            label = { Text("Auth Header Value (Optional)") },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = intervalSeconds,
            onValueChange = { intervalSeconds = it.filter { char -> char.isDigit() } },
            label = { Text("Upload Interval (seconds)") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(16.dp))

        Button(
            onClick = {
                sharedPreferences.edit {
                    putString("SERVER_URL", serverUrl)
                    putString("FIELD_NAME", fieldName)
                    putString("AUTH_HEADER_NAME", authHeaderName)
                    putString("AUTH_HEADER_VALUE", authHeaderValue)
                    putString("INTERVAL_SECONDS", intervalSeconds)
                    apply()
                }
                Toast.makeText(context, "Configuration saved!", Toast.LENGTH_SHORT).show()
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Save")
        }

        Spacer(modifier = Modifier.height(8.dp))

        Button(
            onClick = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    startMediaProjection.launch(mediaProjectionManager.createScreenCaptureIntent())
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Start")
        }

        Spacer(modifier = Modifier.height(8.dp))

        Button(
            onClick = { context.stopService(Intent(context, ScreenshotService::class.java)) },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Stop")
        }
    }
}

@Preview(showBackground = true)
@Composable
fun MainScreenPreview() {
    ScreenShotTheme {
        MainScreen()
    }
}
