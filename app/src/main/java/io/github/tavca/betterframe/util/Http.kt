package io.github.tavca.betterframe.util

import android.content.Context
import android.os.Build
import io.github.tavca.betterframe.BuildConfig
import io.github.tavca.betterframe.R
import okhttp3.OkHttpClient
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

object Http {
    const val USER_AGENT = "BetterFrame/${BuildConfig.VERSION_NAME} (Android)"

    /** A browser-like user agent for pages that serve less data to unknown clients (Google Photos). */
    const val BROWSER_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"

    fun createClient(context: Context): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.MINUTES)
            .followRedirects(true)
            .addInterceptor { chain ->
                val req = chain.request()
                if (req.header("User-Agent") != null) chain.proceed(req)
                else chain.proceed(req.newBuilder().header("User-Agent", USER_AGENT).build())
            }
        // Android before 7.1.1 does not trust the Let's Encrypt root, which most self-hosted
        // servers (WebDAV, JSON, RSS) use. Add it on top of the system roots.
        if (Build.VERSION.SDK_INT < 25) {
            runCatching {
                val tm = extendedTrustManager(context)
                val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf(tm), null) }
                builder.sslSocketFactory(ssl.socketFactory, tm)
            }
        }
        return builder.build()
    }

    private fun extendedTrustManager(context: Context): X509TrustManager {
        val system = trustManagerFor(null)
        val cf = CertificateFactory.getInstance("X.509")
        val extra = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
        listOf(R.raw.isrg_root_x1, R.raw.isrg_root_x2).forEachIndexed { i, res ->
            context.resources.openRawResource(res).use { extra.setCertificateEntry("extra$i", cf.generateCertificate(it)) }
        }
        val bundled = trustManagerFor(extra)
        return object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) =
                system.checkClientTrusted(chain, authType)

            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                try {
                    system.checkServerTrusted(chain, authType)
                } catch (e: CertificateException) {
                    bundled.checkServerTrusted(chain, authType)
                }
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> =
                system.acceptedIssuers + bundled.acceptedIssuers
        }
    }

    private fun trustManagerFor(keyStore: KeyStore?): X509TrustManager {
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        tmf.init(keyStore)
        return tmf.trustManagers.filterIsInstance<X509TrustManager>().first()
    }
}
