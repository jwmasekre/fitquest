package com.fitquest

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.fitquest.ui.theme.FitquestTheme

/** Health Connect requires a privacy/rationale screen. Replace with a real privacy policy before release. */
class PermissionsRationaleActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            FitquestTheme {
                Surface {
                    // Edge-to-edge is enforced on new Android versions: keep text clear of system bars.
                    Column(Modifier.safeDrawingPadding().padding(24.dp)) {
                        Text("How FitQuest uses your health data", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            "FitQuest reads calories burned, distance and exercise sessions to power your " +
                                "character: calories become skill XP, distance moves you between locations, and " +
                                "logged cardio can be applied to travel. Data stays on this device and is never shared.",
                            modifier = Modifier.padding(top = 16.dp),
                        )
                    }
                }
            }
        }
    }
}
