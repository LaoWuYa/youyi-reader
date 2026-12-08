package com.youyi.reader.web

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.youyi.reader.databinding.ActivityWebbrowseBinding
import com.youyi.reader.reader.ReaderActivity
import com.youyi.reader.rules.RuleEngine

class WebBrowseActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_URL = "extra_url"
    }

    private lateinit var binding: ActivityWebbrowseBinding
    /** 本次页面加载中被拦截的请求数（页面加载完成时提示用户） */
    private var blockedCount = 0

    /** 刷新广告拦截按钮文案：反映当前站点是否在白名单中 */
    private fun refreshAdBlockButton() {
        val host = Uri.parse(binding.webView.url ?: intent.getStringExtra(EXTRA_URL)).host?.lowercase()
        val off = AdBlocker.isWhitelisted(this, host)
        binding.adBlockBtn.text = if (off) "🛡 广告拦截：关" else "🛡 广告拦截：开"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityWebbrowseBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val url = intent.getStringExtra(EXTRA_URL) ?: "https://www.suduguu.com/"

        binding.backBtn.setOnClickListener { finish() }
        binding.refreshBtn.setOnClickListener { binding.webView.reload() }
        binding.addrBar.setText(url)
        binding.addrBar.setOnEditorActionListener { _, _, _ ->
            var target = binding.addrBar.text.toString().trim()
            if (!target.startsWith("http")) target = "https://$target"
            binding.webView.loadUrl(target)
            true
        }

        // 广告拦截开关：当前站点加入/移出白名单（误拦时可自救）
        binding.adBlockBtn.setOnClickListener {
            val host = Uri.parse(binding.webView.url ?: url).host?.lowercase()
            if (host.isNullOrBlank()) {
                Toast.makeText(this, "无法识别当前站点", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (AdBlocker.isWhitelisted(this, host)) {
                AdBlocker.removeWhitelist(this, host)
                Toast.makeText(this, "已恢复对 $host 的广告拦截", Toast.LENGTH_SHORT).show()
            } else {
                AdBlocker.addWhitelist(this, host)
                Toast.makeText(this, "已对 $host 关闭广告拦截", Toast.LENGTH_SHORT).show()
            }
            refreshAdBlockButton()
            binding.webView.reload()
        }
        refreshAdBlockButton()

        binding.webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = false
            mediaPlaybackRequiresUserGesture = true // 省电：禁止自动播放
            // 弹窗广告拦截：禁止 JS 自动开新窗口、不支持多窗口，弹窗类广告直接失效
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
        }
        binding.webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val req = request ?: return super.shouldInterceptRequest(view, request)
                // 广告拦截：仅拦子资源（广告脚本/统计/浮层），主文档（正文页）永不拦截；
                // 用户白名单站点直接放行
                return if (AdBlocker.isBlocked(this@WebBrowseActivity, req.url.toString(), req.isForMainFrame)) {
                    blockedCount++
                    AdBlocker.emptyResponse()
                } else {
                    super.shouldInterceptRequest(view, request)
                }
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val u = request?.url?.toString() ?: return false
                // 只放行 http/https；拦截 intent://、market:// 等广告跳转劫持（拉起外部 App）
                return if (u.startsWith("http://") || u.startsWith("https://")) {
                    false
                } else {
                    Toast.makeText(this@WebBrowseActivity, "已拦截外部跳转", Toast.LENGTH_SHORT).show()
                    true
                }
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(view, url, favicon)
                blockedCount = 0
                refreshAdBlockButton()
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (blockedCount > 0) {
                    Toast.makeText(
                        this@WebBrowseActivity,
                        "已拦截 $blockedCount 个广告请求",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
        binding.webView.webChromeClient = WebChromeClient()
        binding.webView.loadUrl(url)

        binding.purifyBtn.setOnClickListener {
            val current = binding.webView.url ?: url
            // 用 matchReadable：只有书籍页/章节页才进阅读器，其他页面提示继续网页浏览
            val rule = RuleEngine.matchReadable(this, current)
            if (rule != null) {
                val intent = Intent(this, ReaderActivity::class.java)
                intent.putExtra(ReaderActivity.EXTRA_URL, current)
                startActivity(intent)
            } else {
                Toast.makeText(this, "该站点暂未配置阅读规则，可在网页模式继续浏览", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onPause() {
        super.onPause()
        binding.webView.onPause() // 省电：页面不可见暂停 WebView
    }

    override fun onResume() {
        super.onResume()
        binding.webView.onResume()
    }

    override fun onDestroy() {
        binding.webView.destroy()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (binding.webView.canGoBack()) {
            binding.webView.goBack()
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }
}
