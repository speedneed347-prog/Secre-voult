package com.photovault.multidrive.domain.upload

import android.content.Context
import android.net.Uri
import java.io.FileNotFoundException
import java.io.InputStream

fun interface MediaStreamOpener {
    fun openInputStream(uriString: String): InputStream
}

class ContentResolverMediaStreamOpener(
    private val context: Context
) : MediaStreamOpener {
    override fun openInputStream(uriString: String): InputStream {
        val uri = Uri.parse(uriString)
        return context.contentResolver.openInputStream(uri)
            ?: throw FileNotFoundException("Cannot open local media URI: $uriString")
    }
}
