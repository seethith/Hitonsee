package com.par9uet.jm.ui.viewModel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.par9uet.jm.core.ToastManager
import com.par9uet.jm.core.network.NetWorkResult
import com.par9uet.jm.data.models.Comic
import com.par9uet.jm.repository.ComicRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ExtractCodeUiState(
    val extractedCode: String? = null,
    val previewComic: Comic? = null,
    val loading: Boolean = false,
)

/**
 * 提取编码 Coordinator（L2）。
 *
 * Screen 只提交「提取」事件并渲染状态；数字提取、详情拉取、错误 toast 都在这里，
 * 避免 Entry 直连 ComicRepository。
 */
class ExtractCodeViewModel(
    private val comicRepository: ComicRepository,
    private val toastManager: ToastManager,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ExtractCodeUiState())
    val uiState = _uiState.asStateFlow()

    fun toast(msg: String) {
        toastManager.showAsync(msg)
    }

    private var fetchJob: Job? = null

    fun extractAndFetch(text: String) {
        val code = extractComicCode(text)
        val comicId = code?.toIntOrNull()?.takeIf { it > 0 }
        if (comicId == null) {
            toastManager.showAsync(
                if (text.any { it.isDigit() }) "提取到的漫画编码超出有效范围"
                else "未检测到数字，无法提取编码"
            )
            return
        }
        fetchJob?.cancel()
        _uiState.update {
            it.copy(extractedCode = code, previewComic = null, loading = true)
        }
        fetchJob = viewModelScope.launch {
            try {
                when (val result = comicRepository.getComicDetail(comicId)) {
                    is NetWorkResult.Success -> {
                        _uiState.update { state ->
                            state.copy(previewComic = result.data, loading = false)
                        }
                    }

                    is NetWorkResult.Error -> {
                        toastManager.showAsync("获取漫画详情失败：${result.message}")
                        _uiState.update { state ->
                            state.copy(extractedCode = null, loading = false)
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                // 协程取消必须原样上抛，不能被当成「获取失败」吞掉。
                throw cancelled
            } catch (error: Exception) {
                toastManager.showAsync("获取漫画详情异常")
                _uiState.update { state ->
                    state.copy(extractedCode = null, loading = false)
                }
            }
        }
    }

    /** 关闭预览弹窗：清掉 preview 与已提取编码，保留输入框文本由 Screen 自行管理。 */
    fun dismissPreview() {
        _uiState.update {
            it.copy(previewComic = null, extractedCode = null)
        }
    }
}

private val EXPLICIT_JM_CODE_REGEX = Regex("""(?i)\bJM\s*([0-9]{3,9})\b""")
private val DIGIT_RUN_REGEX = Regex("""\d+""")

/**
 * Extracts a JM comic ID from pasted text:
 * 1. Prefers an explicit `JM123456` mention.
 * 2. Otherwise prefers the last standalone 5-9 digit run (avoiding leading years like `2026`).
 * 3. Falls back to the concatenated digits only when no valid standalone run exists (e.g. spaced
 *    digits like `422 866`), still guarded by `Int` range.
 */
internal fun extractComicCode(text: String): String? {
    EXPLICIT_JM_CODE_REGEX.find(text)?.groupValues?.getOrNull(1)?.let { return it }
    val runs = DIGIT_RUN_REGEX.findAll(text).map { it.value }.toList()
    if (runs.isEmpty()) return null
    if (runs.size == 1) return runs.single()
    runs.lastOrNull { it.length in 5..9 && it.toIntOrNull() != null }?.let { return it }
    val joined = runs.joinToString("")
    if (joined.toIntOrNull() != null) return joined
    return runs.firstOrNull { it.toIntOrNull() != null }
}
