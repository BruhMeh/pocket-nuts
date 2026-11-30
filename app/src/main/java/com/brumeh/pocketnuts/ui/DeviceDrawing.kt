package com.brumeh.pocketnuts.ui

import android.content.Context
import android.hardware.display.DisplayManager
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import com.brumeh.pocketnuts.device.DeviceForm
import com.brumeh.pocketnuts.device.DeviceProfile

/** The drawing of the model's body: from its profile, or guessed from the screens for unknown ones. */
@Composable
fun DeviceDrawing(profile: DeviceProfile?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val form = remember(profile) { profile?.form ?: guessForm(context) }
    Image(painterResource(form.drawing), contentDescription = null, modifier = modifier, contentScale = ContentScale.Fit)
}

private fun guessForm(context: Context): DeviceForm = runCatching {
    val displays = context.getSystemService(DisplayManager::class.java).displays
    val mode = displays.first().mode
    DeviceForm.guess(
        displays.size,
        maxOf(mode.physicalWidth, mode.physicalHeight),
        minOf(mode.physicalWidth, mode.physicalHeight),
    )
}.getOrDefault(DeviceForm.WIDE)
