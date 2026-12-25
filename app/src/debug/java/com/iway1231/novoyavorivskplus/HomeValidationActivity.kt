package com.iway1231.novoyavorivskplus

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.iway1231.novoyavorivskplus.api.PowerApi
import com.iway1231.novoyavorivskplus.ui.theme.НовояворівськTheme
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

/** Debug-only entry point for the real home screen with an on-device fixture server. */
class HomeValidationActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val port = intent.getIntExtra("fixture_port", -1)
        require(port in 1..65535)
        val api = Retrofit.Builder()
            .baseUrl("http://127.0.0.1:$port/")
            .addConverterFactory(GsonConverterFactory.create())
            .build().create(PowerApi::class.java)
        setContent {
            НовояворівськTheme(darkTheme = true) {
                androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
                    HomeScreen(true, {}, api, "home_validation", false)
                }
            }
        }
    }
}
