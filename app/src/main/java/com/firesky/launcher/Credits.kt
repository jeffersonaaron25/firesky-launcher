package com.firesky.launcher

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource

/** TMDB asks for these words, in the application itself. */
internal const val TMDB_NOTICE = "This application uses TMDB and the TMDB APIs but is not endorsed, certified, or otherwise approved by TMDB."

private val SOURCES = listOf(
    "Where to watch" to "JustWatch, through TMDB",
    "Links into apps" to "Wikidata (CC0)",
    "Weather and air" to "Open-Meteo.com (CC BY 4.0)",
    "Space station" to "CelesTrak",
    "Northern lights" to "NOAA Space Weather Prediction Center",
    "Stars" to "d3-celestial and the Milky Way Outline Catalog",
    "Typeface" to "Outfit (SIL Open Font License)",
)

/** Where everything FireSky shows comes from. TMDB's logo stays smaller than FireSky's own name, as TMDB asks. */
@Composable
internal fun Credits(shown: Boolean) {
    val z = LocalDz.current
    AnimatedVisibility(shown, enter = fadeIn(tween(250)), exit = fadeOut(tween(200))) {
        Box(Modifier.fillMaxSize().background(Color(0xFF070910)).padding(z.d(90), z.d(64))) {
            Column {
                T("FIRESKY", 30f, 600, .9f, spacing = .14f)
                Spacer(Modifier.height(z.d(34)))
                T("Films, shows and pictures", 22f, 600)
                Spacer(Modifier.height(z.d(14)))
                Image(painterResource(R.drawable.tmdb), "TMDB", Modifier.width(z.d(154)).height(z.d(20)))
                Spacer(Modifier.height(z.d(14)))
                T(TMDB_NOTICE, 19f, 400, .85f, lines = 2)
                Spacer(Modifier.height(z.d(30)))
                Column(verticalArrangement = Arrangement.spacedBy(z.d(11))) {
                    for ((what, who) in SOURCES) Row {
                        Box(Modifier.width(z.d(240))) { T(what, 19f, 400, .6f) }
                        T(who, 19f, 500)
                    }
                }
            }
            T("Back to close", 18f, 400, .65f, modifier = Modifier.align(Alignment.BottomStart))
        }
    }
}
