package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.photovault.multidrive.PhotoVaultApplication
import com.photovault.multidrive.ui.PhotoVaultApp
import com.photovault.multidrive.ui.PhotoVaultViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: PhotoVaultViewModel by viewModels {
        PhotoVaultViewModel.Factory((application as PhotoVaultApplication).container)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PhotoVaultApp(viewModel = viewModel)
        }
    }
}
