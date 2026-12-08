package com.youyi.reader.web

import android.content.Intent
import android.os.Bundle
import android.webkit.WebChromeClient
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

        binding.webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = false
            mediaPlaybackRequiresUserGesture = true // 省电：禁止自动播放
        }
        binding.webView.webViewClient = object : WebViewClient() {}
        binding.webView.webChromeClient = WebChromeClient()
        binding.webView.loadUrl(url)

        binding.purifyBtn.setOnClickListener {
            val current = binding.webView.url ?: url
            val rule = RuleEngine.match(this, current)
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
