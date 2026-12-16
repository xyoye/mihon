package eu.kanade.tachiyomi.ui.reader.viewer.webtoon

import android.view.LayoutInflater
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updateMargins
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView
import com.xyoye.mihon.thirdparty.content.ThirdPartyPageLoader
import eu.kanade.presentation.util.formattedMessage
import eu.kanade.tachiyomi.databinding.ReaderErrorBinding
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.loader.ReaderCacheMissingPageException
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.viewer.ReaderPageImageView
import eu.kanade.tachiyomi.ui.reader.viewer.ReaderProgressIndicator
import eu.kanade.tachiyomi.ui.webview.WebViewActivity
import eu.kanade.tachiyomi.util.system.dpToPx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import logcat.LogPriority
import okio.Buffer
import okio.BufferedSource
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR

/**
 * Holder of the webtoon reader for a single page of a chapter.
 *
 * @param frame the root view for this holder.
 * @param viewer the webtoon viewer.
 * @constructor creates a new webtoon holder.
 */
class WebtoonPageHolder(
    private val frame: ReaderPageImageView,
    viewer: WebtoonViewer,
) : WebtoonBaseHolder(frame, viewer) {

    /**
     * Loading progress bar to indicate the current progress.
     */
    private val progressIndicator = createProgressIndicator()

    /**
     * Progress bar container. Needed to keep a minimum height size of the holder, otherwise the
     * adapter would create more views to fill the screen, which is not wanted.
     */
    private lateinit var progressContainer: ViewGroup

    /**
     * Error layout to show when the image fails to load.
     */
    private var errorLayout: ReaderErrorBinding? = null

    /**
     * Getter to retrieve the height of the recycler view.
     */
    private val parentHeight
        get() = viewer.recycler.height

    /**
     * Page of a chapter.
     */
    var page: ReaderPage? = null
        private set

    private val scope = MainScope()

    /**
     * Job for loading the page.
     */
    private var loadJob: Job? = null

    // Wait for prefetched remote pages to commit to disk so off-screen holders do not initiate extra network requests.
    private var cachedPageObserverJob: Job? = null

    // A fully read remote page does not need another request after page switching.
    private var imageLoadCompleted = false

    // Whether this task was triggered by a committed page; such tasks must not be cancelled by current-page network prioritization.
    private var isCacheOnlyLoad = false

    init {
        refreshLayoutParams()

        frame.onImageLoaded = { onImageDecoded() }
        frame.onImageLoadError = { error -> setError(error) }
        frame.onScaleChanged = { viewer.activity.hideMenu() }
    }

    /**
     * Binds the given [page] with this view holder, subscribing to its state.
     */
    fun bind(page: ReaderPage) {
        val pageChanged = this.page != page
        this.page = page
        loadJob?.cancel()
        loadJob = null
        cachedPageObserverJob?.cancel()
        cachedPageObserverJob = null
        isCacheOnlyLoad = false
        if (pageChanged) {
            imageLoadCompleted = false
        }
        if (isThirdPartyPage()) {
            observeCachedRemotePage()
        } else {
            startPageLoad(readCachedPageOnly = false)
        }
        refreshLayoutParams()
    }

    /** Gives the current page priority in the source bridge. */
    fun prioritizeRemotePageLoad() {
        if (!isThirdPartyPage()) return
        startPageLoad(readCachedPageOnly = false)
    }

    /** Cancels reads for non-current remote pages so underlying Range requests are cancelled synchronously. */
    fun cancelRemotePageLoad() {
        if (!isThirdPartyPage() || imageLoadCompleted || isCacheOnlyLoad) return
        loadJob?.cancel()
        loadJob = null
        isCacheOnlyLoad = false
    }

    /** Waits for a bound remote page to finish disk prefetch, then decodes it using plugin-source holder semantics. */
    private fun observeCachedRemotePage() {
        val observedPage = page ?: return
        val loader = observedPage.chapter.pageLoader as? ThirdPartyPageLoader ?: return
        cachedPageObserverJob = scope.launch {
            loader.cachedPageIndexes.first { observedPage.index in it }
            if (page == observedPage) {
                startPageLoad(readCachedPageOnly = true)
            }
        }
    }

    /**
     * Starts page-state collection and image reading without creating duplicate tasks for the same holder.
     *
     * @param readCachedPageOnly Whether this was triggered by an already committed page.
     */
    private fun startPageLoad(readCachedPageOnly: Boolean) {
        if (loadJob?.isActive == true || imageLoadCompleted) return
        isCacheOnlyLoad = readCachedPageOnly
        loadJob = scope.launch { loadPageAndProcessStatus() }
    }

    /** Gives the current page priority in the source bridge. */
    private fun isThirdPartyPage(): Boolean {
        return page?.chapter?.pageLoader is ThirdPartyPageLoader
    }

    private fun refreshLayoutParams() {
        frame.layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            if (!viewer.isContinuous) {
                bottomMargin = 15.dpToPx
            }

            marginEnd = viewer.recycler.sidePaddingPixels
            marginStart = viewer.recycler.sidePaddingPixels
        }
    }

    /**
     * Called when the view is recycled and added to the view pool.
     */
    override fun recycle() {
        loadJob?.cancel()
        loadJob = null
        cachedPageObserverJob?.cancel()
        cachedPageObserverJob = null
        imageLoadCompleted = false
        isCacheOnlyLoad = false
        page = null

        removeErrorLayout()
        frame.recycle()
        progressIndicator.setProgress(0)
        progressContainer.isVisible = true
    }

    /**
     * Loads the page and processes changes to the page's status.
     *
     * Returns immediately if there is no page or the page has no PageLoader.
     * Otherwise, this function does not return. It will continue to process status changes until
     * the Job is cancelled.
     */
    private suspend fun loadPageAndProcessStatus() {
        val page = page ?: return
        val loader = page.chapter.pageLoader ?: return
        supervisorScope {
            launch(Dispatchers.IO) {
                loader.loadPage(page)
            }
            page.statusFlow.collectLatest { state ->
                when (state) {
                    Page.State.Queue -> setQueued()
                    Page.State.LoadPage -> setLoading()
                    Page.State.DownloadImage -> {
                        setDownloading()
                        page.progressFlow.collectLatest { value ->
                            progressIndicator.setProgress(value)
                        }
                    }
                    Page.State.Ready -> setImage()
                    is Page.State.Error -> setError(state.error)
                }
            }
        }
    }

    /**
     * Called when the page is queued.
     */
    private fun setQueued() {
        progressContainer.isVisible = true
        progressIndicator.show()
        removeErrorLayout()
    }

    /**
     * Called when the page is loading.
     */
    private fun setLoading() {
        progressContainer.isVisible = true
        progressIndicator.show()
        removeErrorLayout()
    }

    /**
     * Called when the page is downloading
     */
    private fun setDownloading() {
        progressContainer.isVisible = true
        progressIndicator.show()
        removeErrorLayout()
    }

    /**
     * Called when the page is ready.
     */
    private suspend fun setImage() {
        progressIndicator.setProgress(0)

        val currentPage = page ?: return
        val loader = currentPage.chapter.pageLoader ?: return
        val streamFn = currentPage.stream

        try {
            val buffer = if (loader is ThirdPartyPageLoader) {
                if (isCacheOnlyLoad) {
                    loader.readCachedPage(currentPage) ?: run {
                        restartCachedPageObserver()
                        return
                    }
                } else {
                    loader.readPage(currentPage)
                }
            } else {
                streamFn ?: return
                runInterruptible(Dispatchers.IO) { streamFn().use { Buffer().readFrom(it) } }
            }
            // Splitting and merging decode the image, which is CPU work
            val (source, isAnimated) = withContext(Dispatchers.Default) {
                val source = process(buffer)
                val isAnimated = ImageUtil.isAnimatedAndSupported(source)
                Pair(source, isAnimated)
            }
            withContext(Dispatchers.Main) {
                frame.setImage(
                    source,
                    isAnimated,
                    ReaderPageImageView.Config(
                        zoomDuration = viewer.config.doubleTapAnimDuration,
                        minimumScaleType = SubsamplingScaleImageView.SCALE_TYPE_FIT_WIDTH,
                        cropBorders = viewer.config.imageCropBorders,
                    ),
                )
                removeErrorLayout()
                imageLoadCompleted = true
            }
        } catch (e: Throwable) {
            // runInterruptible may express coroutine cancellation as InterruptedIOException; restore cancellation semantics to avoid a false error state.
            currentCoroutineContext().ensureActive()
            logcat(LogPriority.ERROR, e)
            withContext(Dispatchers.Main) {
                setError(e)
            }
        }
    }

    /** Stops this holder's remote network read. */
    private fun restartCachedPageObserver() {
        val currentLoadJob = loadJob
        loadJob = null
        isCacheOnlyLoad = false
        cachedPageObserverJob?.cancel()
        cachedPageObserverJob = null
        observeCachedRemotePage()
        currentLoadJob?.cancel()
    }

    private fun process(imageSource: BufferedSource): BufferedSource {
        if (viewer.config.dualPageRotateToFit) {
            return rotateDualPage(imageSource)
        }

        if (viewer.config.dualPageSplit) {
            val isDoublePage = ImageUtil.isWideImage(imageSource)
            if (isDoublePage) {
                val upperSide = if (viewer.config.dualPageInvert) ImageUtil.Side.LEFT else ImageUtil.Side.RIGHT
                return ImageUtil.splitAndMerge(imageSource, upperSide)
            }
        }

        return imageSource
    }

    private fun rotateDualPage(imageSource: BufferedSource): BufferedSource {
        val isDoublePage = ImageUtil.isWideImage(imageSource)
        return if (isDoublePage) {
            val rotation = if (viewer.config.dualPageRotateToFitInvert) -90f else 90f
            ImageUtil.rotateImage(imageSource, rotation)
        } else {
            imageSource
        }
    }

    /**
     * Called when the page has an error.
     */
    private fun setError(error: Throwable?) {
        progressContainer.isVisible = false
        initErrorLayout(error)
    }

    /**
     * Called when the image is decoded and going to be displayed.
     */
    private fun onImageDecoded() {
        progressContainer.isVisible = false
        removeErrorLayout()
    }

    /**
     * Creates a new progress bar.
     */
    private fun createProgressIndicator(): ReaderProgressIndicator {
        progressContainer = FrameLayout(context)
        frame.addView(progressContainer, MATCH_PARENT, parentHeight)

        val progress = ReaderProgressIndicator(context).apply {
            updateLayoutParams<FrameLayout.LayoutParams> {
                updateMargins(top = parentHeight / 4)
            }
        }
        progressContainer.addView(progress)
        return progress
    }

    /**
     * Initializes a button to retry pages.
     */
    private fun initErrorLayout(error: Throwable?): ReaderErrorBinding {
        if (errorLayout == null) {
            errorLayout = ReaderErrorBinding.inflate(LayoutInflater.from(context), frame, true)
            errorLayout?.root?.layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, (parentHeight * 0.8).toInt())
            errorLayout?.actionRetry?.setOnClickListener {
                page?.let { it.chapter.pageLoader?.retryPage(it) }
            }
        }

        // Missing cache-only pages are expected placeholders and have no meaningful retry action.
        errorLayout?.actionRetry?.isVisible = error !is ReaderCacheMissingPageException

        val imageUrl = page?.imageUrl
        errorLayout?.actionOpenInWebView?.isVisible = imageUrl != null
        if (imageUrl != null) {
            if (imageUrl.startsWith("http", true)) {
                errorLayout?.actionOpenInWebView?.setOnClickListener {
                    val sourceId = viewer.activity.viewModel.manga?.source

                    val intent = WebViewActivity.newIntent(context, imageUrl, sourceId)
                    context.startActivity(intent)
                }
            }
        }

        errorLayout?.errorMessage?.text = if (error is ReaderCacheMissingPageException) {
            // Placeholder pages show only localized page-number text and never expose internal exception types.
            error.message
        } else {
            with(context) { error?.formattedMessage }
                ?: context.stringResource(MR.strings.decode_image_error)
        }

        return errorLayout!!
    }

    /**
     * Removes the decode error layout from the holder, if found.
     */
    private fun removeErrorLayout() {
        errorLayout?.let {
            frame.removeView(it.root)
            errorLayout = null
        }
    }
}
