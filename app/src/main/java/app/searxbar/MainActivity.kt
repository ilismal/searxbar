package app.searxbar

import android.annotation.SuppressLint
import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.net.toUri
import androidx.core.content.getSystemService
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import app.searxbar.databinding.ActivityMainBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    companion object {
        const val ACTION_FOCUS_SEARCH = "app.searxbar.action.FOCUS_SEARCH"
        private const val STATE_WEBVIEW = "webview"
    }

    private lateinit var binding: ActivityMainBinding
    private val webView: WebView get() = binding.webView

    private var instance: String? = null
    private var defaultUserAgent: String = ""

    private val suggestionAdapter by lazy { SuggestionAdapter(this) }
    private var suggestionJob: Job? = null

    /** True mientras se navega por el flujo de login de Cloudflare Access / proveedor de identidad. */
    private var authInProgress = false

    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (webView.canGoBack()) webView.goBack() else showEmptyState()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.updatePadding(left = bars.left, top = bars.top, right = bars.right, bottom = maxOf(bars.bottom, ime.bottom))
            WindowInsetsCompat.CONSUMED
        }

        onBackPressedDispatcher.addCallback(this, backCallback)
        instance = Prefs.instanceUrl(this)

        setupToolbar()
        setupWebView()

        val webState = savedInstanceState?.getBundle(STATE_WEBVIEW)
        if (webState != null) {
            webView.restoreState(webState)
            showResults()
        } else {
            showEmptyState()
        }

        if (savedInstanceState == null) handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
        applyUserAgent()
        val current = Prefs.instanceUrl(this)
        if (current != instance) {
            // La instancia ha cambiado en ajustes: empezamos de cero
            instance = current
            webView.clearHistory()
            showEmptyState()
        }
        updateEmptyState()
    }

    override fun onPause() {
        CookieManager.getInstance().flush()
        webView.onPause()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (webView.isVisible) outState.putBundle(STATE_WEBVIEW, Bundle().also { webView.saveState(it) })
    }

    override fun onDestroy() {
        webView.destroy()
        super.onDestroy()
    }

    // region Intents

    private fun handleIntent(intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_WEB_SEARCH ->
                intent.getStringExtra(SearchManager.QUERY)?.let(::search)
            Intent.ACTION_SEND ->
                intent.getStringExtra(Intent.EXTRA_TEXT)?.let(::search)
            Intent.ACTION_PROCESS_TEXT ->
                intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()?.let(::search)
            ACTION_FOCUS_SEARCH -> focusSearch()
        }
    }

    // endregion

    // region UI

    private fun setupToolbar() {
        binding.toolbar.inflateMenu(R.menu.main)
        binding.toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_home -> { instance?.let(::load); true }
                R.id.action_refresh -> { webView.reload(); true }
                R.id.action_share -> { webView.url?.let(::shareUrl); true }
                R.id.action_open_browser -> { webView.url?.toUri()?.let(::openInBrowser); true }
                R.id.action_logout -> { instance?.let { load(CloudflareAccess.logoutUrl(it)) }; true }
                R.id.action_settings -> { openSettings(); true }
                else -> false
            }
        }

        binding.searchInput.setOnEditorActionListener { v, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_GO) {
                search(v.text.toString())
                true
            } else {
                false
            }
        }
        setupSuggestions()
        binding.configureButton.setOnClickListener { openSettings() }
        binding.pickPublicButton.setOnClickListener {
            startActivity(Intent(this, InstancePickerActivity::class.java))
        }
    }

    private fun setupSuggestions() {
        binding.searchInput.setAdapter(suggestionAdapter)
        binding.searchInput.setOnItemClickListener { _, _, position, _ ->
            search(suggestionAdapter.getItem(position))
        }
        binding.searchInput.doAfterTextChanged { requestSuggestions(it?.toString().orEmpty()) }
    }

    private fun requestSuggestions(text: String) {
        suggestionJob?.cancel()
        val query = text.trim()
        val base = instance
        val source = Prefs.suggestionSource(this)
        if (!binding.searchInput.hasFocus() || base == null || source == Suggestions.SOURCE_OFF || query.length < 2) {
            suggestionAdapter.submit(emptyList())
            return
        }
        suggestionJob = lifecycleScope.launch {
            delay(250) // espera a que se deje de teclear
            val userAgent = webView.settings.userAgentString
            val cookies = CookieManager.getInstance().getCookie(base)
            val results = Suggestions.fetch(base, query, source, userAgent, cookies)
            val input = binding.searchInput
            if (!input.hasFocus() || input.text.toString().trim() != query) return@launch
            suggestionAdapter.submit(results)
            if (results.isNotEmpty()) input.showDropDown() else input.dismissDropDown()
        }
    }

    private fun showResults() {
        binding.emptyState.isVisible = false
        webView.isVisible = true
        backCallback.isEnabled = true
        updateMenu()
    }

    private fun showEmptyState() {
        webView.stopLoading()
        webView.isVisible = false
        authInProgress = false
        binding.progress.hide()
        binding.emptyState.isVisible = true
        backCallback.isEnabled = false
        updateEmptyState()
        updateMenu()
    }

    private fun updateEmptyState() {
        val host = instance?.toUri()?.host
        binding.emptyTitle.setText(if (host != null) R.string.empty_title else R.string.empty_title_unconfigured)
        binding.emptyMessage.text =
            if (host != null) getString(R.string.empty_message, host) else getString(R.string.empty_message_unconfigured)
        binding.configureButton.isVisible = host == null
        binding.pickPublicButton.isVisible = host == null
    }

    private fun updateMenu() {
        val menu = binding.toolbar.menu
        val showing = webView.isVisible
        val configured = instance != null
        menu.findItem(R.id.action_refresh).isEnabled = showing
        menu.findItem(R.id.action_share).isEnabled = showing
        menu.findItem(R.id.action_open_browser).isEnabled = showing
        menu.findItem(R.id.action_home).isEnabled = configured
        menu.findItem(R.id.action_logout).isEnabled = configured
    }

    private fun focusSearch() {
        binding.searchInput.post {
            binding.searchInput.requestFocus()
            binding.searchInput.selectAll()
            WindowCompat.getInsetsController(window, binding.searchInput).show(WindowInsetsCompat.Type.ime())
        }
    }

    private fun hideKeyboard() {
        WindowCompat.getInsetsController(window, binding.searchInput).hide(WindowInsetsCompat.Type.ime())
        binding.searchInput.clearFocus()
    }

    private fun showMessage(text: CharSequence) {
        Snackbar.make(binding.root, text, Snackbar.LENGTH_LONG).show()
    }

    // endregion

    // region Navegación

    private fun search(query: String) {
        val q = query.trim()
        if (q.isEmpty()) return
        val base = instance ?: run {
            showMessage(getString(R.string.empty_title_unconfigured))
            openSettings()
            return
        }
        suggestionJob?.cancel()
        binding.searchInput.dismissDropDown()
        hideKeyboard()
        binding.searchInput.setText(q, false)
        load(Prefs.searchUrl(base, q))
    }

    private fun load(url: String) {
        showResults()
        webView.loadUrl(url)
    }

    private fun openSettings() {
        startActivity(Intent(this, SettingsActivity::class.java))
    }

    private fun isInstance(uri: Uri): Boolean {
        val host = instance?.toUri()?.host ?: return false
        return uri.host.equals(host, ignoreCase = true)
    }

    private fun isHttp(uri: Uri): Boolean = uri.scheme?.lowercase() in setOf("http", "https")

    /** Abre un enlace ajeno a la instancia. Devuelve true si se ha gestionado fuera del WebView. */
    private fun openExternal(uri: Uri): Boolean = when (Prefs.linkMode(this)) {
        Prefs.LinkMode.WEBVIEW -> false
        Prefs.LinkMode.BROWSER -> { openInBrowser(uri); true }
        Prefs.LinkMode.CUSTOM_TAB -> {
            try {
                CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(this, uri)
            } catch (e: ActivityNotFoundException) {
                openInBrowser(uri)
            }
            true
        }
    }

    /**
     * Abre la URL en el navegador predeterminado, aunque haya otra app
     * registrada para ese dominio (YouTube, Reddit...).
     */
    private fun openInBrowser(uri: Uri) {
        val intent = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
        defaultBrowserPackage()?.let { intent.setPackage(it) }
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            try {
                startActivity(intent.setPackage(null))
            } catch (e: ActivityNotFoundException) {
                showMessage(getString(R.string.error_no_app))
            }
        }
    }

    /** Paquete del navegador predeterminado, o null si no hay uno elegido. */
    private fun defaultBrowserPackage(): String? {
        val probe = Intent(Intent.ACTION_VIEW, "https://example.com".toUri()).addCategory(Intent.CATEGORY_BROWSABLE)
        val info = packageManager.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY) ?: return null
        // "android" es el selector del sistema: no hay navegador predeterminado
        return info.activityInfo?.packageName?.takeUnless { it == "android" }
    }

    /** Esquemas no web (intent:, mailto:, tel:, market:...). */
    private fun openNonHttp(uri: Uri) {
        try {
            val intent = if (uri.scheme == "intent") {
                Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME).apply {
                    addCategory(Intent.CATEGORY_BROWSABLE)
                    component = null
                    selector = null
                }
            } else {
                Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
            }
            try {
                startActivity(intent)
            } catch (e: ActivityNotFoundException) {
                // Solo http(s): un "javascript:" se ejecutaría en la página principal
                intent.getStringExtra("browser_fallback_url")?.toUri()?.takeIf(::isHttp)?.let(::openFallback)
                    ?: showMessage(getString(R.string.error_no_app))
            }
        } catch (e: Exception) {
            showMessage(getString(R.string.error_no_app))
        }
    }

    /** Alternativa web de un enlace intent: sigue las mismas reglas que un enlace normal. */
    private fun openFallback(uri: Uri) {
        if (isInstance(uri) || authInProgress || !openExternal(uri)) webView.loadUrl(uri.toString())
    }

    private fun shareUrl(url: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, url)
        }
        startActivity(Intent.createChooser(send, null))
    }

    private fun copyUrl(url: String) {
        getSystemService<ClipboardManager>()?.setPrimaryClip(ClipData.newRawUri(null, url.toUri()))
        // Desde Android 13 el sistema ya muestra su propio aviso al copiar
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) showMessage(getString(R.string.link_copied))
    }

    /** Muestra un aviso con opción de volver a iniciar sesión en Cloudflare Access. */
    private fun showAccessDenied(failed: Uri) {
        val base = instance ?: return
        Snackbar.make(binding.root, R.string.access_denied, Snackbar.LENGTH_INDEFINITE)
            .setAction(R.string.action_login) {
                CloudflareAccess.clearSession(base)
                // Al no haber sesión, Access redirige al login y después vuelve a esta URL
                webView.loadUrl(if (isInstance(failed)) failed.toString() else base)
            }
            .show()
    }

    // endregion

    // region WebView

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        defaultUserAgent = webView.settings.userAgentString
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = true
            displayZoomControls = false
            // Los enlaces con target="_blank" y window.open() se cargan en la misma vista
            setSupportMultipleWindows(false)
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            // Algunos proveedores de identidad necesitan cookies de terceros durante el login
            setAcceptThirdPartyCookies(webView, true)
        }
        // Mantener pulsado un enlace muestra sus opciones; sin enlace sigue la selección de texto normal
        webView.setOnLongClickListener {
            val url = linkUnderFinger()
            if (url != null) showLinkMenu(url)
            url != null
        }
        webView.webViewClient = Client()
        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                binding.progress.setProgressCompat(newProgress, true)
            }
        }
    }

    /**
     * Google y otros proveedores bloquean el login dentro de WebViews detectando
     * el marcador "; wv" y "Version/x.y" del user agent. Quitarlos permite
     * completar el inicio de sesión de Cloudflare Access con esos proveedores.
     */
    private fun applyUserAgent() {
        webView.settings.userAgentString = if (Prefs.hideWebViewUa(this)) {
            defaultUserAgent.replace("; wv", "").replace(Regex("""Version/\S+\s"""), "")
        } else {
            defaultUserAgent
        }
    }

    private fun showLinkMenu(url: String) {
        val options = arrayOf(
            getString(R.string.ctx_open_browser),
            getString(R.string.ctx_copy_link),
            getString(R.string.ctx_share_link),
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(url)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> openInBrowser(url.toUri())
                    1 -> copyUrl(url)
                    2 -> shareUrl(url)
                }
            }
            .show()
    }

    /** URL http(s) del enlace bajo el dedo, o null si no se ha pulsado un enlace. */
    private fun linkUnderFinger(): String? {
        val hit = webView.hitTestResult
        val url = when (hit.type) {
            WebView.HitTestResult.SRC_ANCHOR_TYPE -> hit.extra
            // En una imagen enlazada, extra es la imagen; el href se pide aparte
            WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                val msg = Handler(Looper.getMainLooper()).obtainMessage()
                webView.requestFocusNodeHref(msg)
                msg.data.getString("url")?.takeIf { it.isNotBlank() } ?: hit.extra
            }
            else -> null
        }
        return url?.takeIf { isHttp(it.toUri()) }
    }

    private fun syncQueryFromUrl(url: String?) {
        val uri = url?.toUri() ?: return
        if (!isInstance(uri) || binding.searchInput.hasFocus()) return
        uri.getQueryParameter("q")?.let { binding.searchInput.setText(it, false) }
    }

    private inner class Client : WebViewClient() {

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val uri = request.url
            return when {
                !isHttp(uri) -> {
                    // Un iframe no puede abrir otras apps sin que el usuario lo toque
                    if (request.isForMainFrame || request.hasGesture()) openNonHttp(uri)
                    true
                }
                isAccessLogin(view, request) -> { authInProgress = true; false }
                isInstance(uri) -> false
                // Durante el login, el proveedor de identidad (Google, GitHub, Okta...) también se queda dentro
                authInProgress -> false
                !request.isForMainFrame -> false
                else -> openExternal(uri)
            }
        }

        /**
         * Login de Cloudflare Access: se sigue dentro de la app. Cualquiera puede crear un equipo en
         * cloudflareaccess.com, así que fuera de la instancia no vale un enlace que toque el usuario:
         * tiene que llevar hasta allí el servidor (302) o la propia página de la instancia (JavaScript
         * o meta refresh).
         */
        private fun isAccessLogin(view: WebView, request: WebResourceRequest): Boolean {
            if (!CloudflareAccess.isAccessUrl(request.url, instance)) return false
            if (isInstance(request.url) || authInProgress || request.isRedirect) return true
            return request.isForMainFrame && !request.hasGesture() && view.url?.toUri()?.let(::isInstance) == true
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            val uri = url.toUri()
            if (CloudflareAccess.isAccessUrl(uri, instance)) authInProgress = true
            else if (isInstance(uri)) authInProgress = false
            binding.progress.show()
        }

        override fun onPageFinished(view: WebView, url: String) {
            binding.progress.hide()
            syncQueryFromUrl(url)
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (!request.isForMainFrame) return
            val fromInstanceOrAccess = isInstance(request.url) || CloudflareAccess.isAccessUrl(request.url, instance)
            if (fromInstanceOrAccess && response.statusCode in setOf(401, 403)) {
                showAccessDenied(request.url)
            }
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) {
                binding.progress.hide()
                showMessage(getString(R.string.error_loading, error.description))
            }
        }
    }

    // endregion
}
