package ch.rezeptli.app.util

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore

/** Der Bildschirm ist endgueltig zu - so raeumt Android ein ViewModel auf. */
fun ViewModel.leave() {
    ViewModelStore().also { it.put("test", this) }.clear()
}
