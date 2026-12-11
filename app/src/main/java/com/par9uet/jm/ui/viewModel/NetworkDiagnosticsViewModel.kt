package com.par9uet.jm.ui.viewModel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.par9uet.jm.diagnostics.NetworkDiagnostics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class NetworkDiagnosticsViewModel internal constructor(
    private val diagnostics: NetworkDiagnostics,
) : ViewModel() {
    val apiLines = diagnostics.apiLines
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), diagnostics.apiSnapshot())
    private val _imageLines = MutableStateFlow(diagnostics.imageSnapshot())
    val imageLines = _imageLines.asStateFlow()
    private val _running = MutableStateFlow(false)
    val running = _running.asStateFlow()
    private val _error = MutableStateFlow(false)
    val error = _error.asStateFlow()
    private val _report = MutableStateFlow("")
    val report = _report.asStateFlow()

    init {
        viewModelScope.launch {
            diagnostics.imageLines.collect { _imageLines.value = it }
        }
    }

    fun chooseApiHost(host: String?) = diagnostics.chooseApiHost(host)

    fun testApi() = runTest { diagnostics.testApi() }

    fun testCdn() = runTest { _imageLines.value = diagnostics.testCdn() }

    fun diagnose() = runTest {
        val result = diagnostics.run()
        _imageLines.value = result.images
        _report.value = result.text
    }

    private fun runTest(block: suspend CoroutineScope.() -> Unit) {
        if (_running.value) return
        _running.value = true
        _error.value = false
        viewModelScope.launch {
            try {
                block()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                _error.value = true
            } finally {
                _running.value = false
            }
        }
    }
}
