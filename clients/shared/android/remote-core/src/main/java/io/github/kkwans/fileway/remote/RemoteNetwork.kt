package io.github.kkwans.fileway.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.net.Proxy
import java.net.InetAddress
import java.net.UnknownHostException
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import okhttp3.Dns
import okhttp3.OkHttpClient

fun lanNetwork(context: Context): Network? = lanNetwork(context, null)

fun lanNetwork(context: Context, targetAddress: String?): Network? {
    val connectivity = context.getSystemService(ConnectivityManager::class.java)
    val candidates = connectivity.allNetworks.filter { network ->
        connectivity.getNetworkCapabilities(network)?.let { caps ->
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
        } == true
    }
    if (candidates.size <= 1) return candidates.firstOrNull()
    val active = connectivity.activeNetwork
    val targetBytes = targetAddress?.let { localAddress(it)?.address }?.takeIf { it.size == 4 }
    if (targetBytes != null) {
        val subnetMatches = candidates.filter { network ->
            connectivity.getLinkProperties(network)?.linkAddresses.orEmpty().any { link ->
                sameIpv4Subnet(link, targetBytes)
            }
        }
        if (subnetMatches.isNotEmpty()) {
            return subnetMatches.firstOrNull { it == active }
                ?: subnetMatches.firstOrNull { connectivity.getNetworkCapabilities(it)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true }
                ?: subnetMatches.first()
        }
    }
    return candidates.firstOrNull { it == active }
        ?: candidates.firstOrNull { connectivity.getNetworkCapabilities(it)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true }
        ?: candidates.first()
}

private fun sameIpv4Subnet(linkAddress: android.net.LinkAddress, targetBytes: ByteArray): Boolean {
    val localBytes = linkAddress.address.address
    if (localBytes.size != 4 || targetBytes.size != 4) return false
    val prefix = linkAddress.prefixLength.coerceIn(0, 32)
    val fullBytes = prefix / 8
    for (i in 0 until fullBytes) {
        if (localBytes[i] != targetBytes[i]) return false
    }
    val remBits = prefix % 8
    if (remBits > 0) {
        val mask = (0xFF shl (8 - remBits)) and 0xFF
        if ((localBytes[fullBytes].toInt() and mask) != (targetBytes[fullBytes].toInt() and mask)) return false
    }
    return true
}

fun lanAddress(context: Context, network: Network): String? {
    val connectivity = context.getSystemService(ConnectivityManager::class.java)
    val addresses = connectivity.getLinkProperties(network)?.linkAddresses.orEmpty()
        .mapNotNull { it.address.hostAddress }.filter { localAddress(it) != null }
    return addresses.firstOrNull { ':' !in it } ?: addresses.firstOrNull { !it.startsWith("fe80:", ignoreCase = true) }
}

/** Trust one QR-verified installation key on this client only. Default hostname
 * verification remains enabled against its stable certificate DNS name.
 * A public-key pin alone would not make a self-signed cert a system trust root. */
internal fun pinnedClient(context: Context, descriptor: TvDescriptor): OkHttpClient {
    val device = TvDescriptor.from(descriptor.json())
    val expected = Base64.getUrlDecoder().decode(device.fingerprint)
    val trust = object : X509TrustManager {
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = throw CertificateException("Client certificates are not accepted")
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            if (chain == null || chain.size != 1) throw CertificateException("Unexpected TV certificate chain")
            val leaf = chain[0]
            val actual = MessageDigest.getInstance("SHA-256").digest(leaf.publicKey.encoded)
            if (!MessageDigest.isEqual(actual, expected)) throw CertificateException("TV installation identity changed")
            leaf.checkValidity()
            leaf.verify(leaf.publicKey)
            if (leaf.basicConstraints >= 0 || leaf.extendedKeyUsage?.contains("1.3.6.1.5.5.7.3.1") != true)
                throw CertificateException("Invalid TV server certificate purpose")
        }
    }
    val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), SecureRandom()) }
    return OkHttpClient.Builder()
        .dns(object:Dns {
            override fun lookup(hostname:String):List<InetAddress>{
                if (hostname != device.serverName) throw UnknownHostException("Only the selected TV is permitted")
                return listOf(requireNotNull(localAddress(device.address)))
            }
        })
        .apply { lanNetwork(context, device.address)?.let { socketFactory(it.socketFactory) } }
        .sslSocketFactory(tls.socketFactory, trust)
        .proxy(Proxy.NO_PROXY)
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .connectTimeout(5, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS).callTimeout(25, TimeUnit.SECONDS)
        .pingInterval(25, TimeUnit.SECONDS).build()
}
