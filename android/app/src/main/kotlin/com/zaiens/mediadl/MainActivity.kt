package com.zaiens.mediadl

import android.os.Bundle
import io.flutter.embedding.android.FlutterActivity
import io.flutter.plugin.common.MethodChannel

class MainActivity : FlutterActivity() {
    private val channel = "com.zaiens.mediadl/native"
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        flutterEngine?.dartExecutor?.binaryMessenger?.let { messenger ->
            MethodChannel(messenger, channel).setMethodCallHandler { call, result ->
                when (call.method) {
                    "platformInfo" -> result.success(mapOf("sdk" to android.os.Build.VERSION.SDK_INT, "package" to packageName))
                    else -> result.notImplemented()
                }
            }
        }
    }
}
