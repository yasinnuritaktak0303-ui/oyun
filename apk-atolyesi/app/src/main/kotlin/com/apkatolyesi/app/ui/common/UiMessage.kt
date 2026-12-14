package com.apkatolyesi.app.ui.common

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.Flow

/** ViewModel'lerden arayüze gönderilen, strings.xml tabanlı kısa bildirim. */
data class UiMessage(@StringRes val res: Int, val args: List<Any> = emptyList()) {
    fun resolve(context: Context): String =
        if (args.isEmpty()) context.getString(res) else context.getString(res, *args.toTypedArray())
}

/** Bildirim akışını Snackbar olarak gösterir. */
@Composable
fun MessageEffect(messages: Flow<UiMessage>, snackbar: SnackbarHostState) {
    val context = LocalContext.current
    LaunchedEffect(messages) {
        messages.collect { snackbar.showSnackbar(it.resolve(context)) }
    }
}
