package com.xingclass.app.ui.util

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper

/** Unwraps the Activity from a Compose `LocalContext` (which may be a themed wrapper). */
fun Context.findActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}
