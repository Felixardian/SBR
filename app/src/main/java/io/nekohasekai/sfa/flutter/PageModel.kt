package io.nekohasekai.sfa.flutter

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore

/** Main thread only. A Flutter page has a shorter lifetime than its Activity. */
internal class PageModel<T : ViewModel>(private val type: Class<T>) {
    private var store: ViewModelStore? = null
    var current: T? = null
        private set

    fun acquire(): T {
        current?.let { return it }
        val owner = ViewModelStore()
        val model = ViewModelProvider(owner, ViewModelProvider.NewInstanceFactory())[type]
        store = owner
        current = model
        return model
    }

    fun release() {
        val owner = store
        current = null
        store = null
        owner?.clear()
    }
}
