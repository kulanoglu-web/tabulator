package de.smartandroid.tabulator.adb

import android.content.Context
import android.os.Build
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import java.util.concurrent.TimeUnit

/**
 * ADB-Identität der App: ein RSA-Schlüssel + selbstsigniertes Zertifikat.
 * Wird einmal erzeugt und im privaten App-Speicher abgelegt. Solange diese Dateien
 * existieren, bleibt die Kopplung mit "Kabelloses Debugging" bzw. die Freigabe
 * "Von diesem Computer immer zulassen" gültig – auch nach Neustarts.
 */
class TabulatorAdbConnectionManager private constructor(context: Context) : AbsAdbConnectionManager() {

    private val keyFile = File(context.filesDir, "adb/adbkey.pk8")
    private val certFile = File(context.filesDir, "adb/adbkey.crt")

    // Nicht "privateKey"/"certificate" nennen: Getter-Namen würden mit den Java-Overrides kollidieren.
    private val key: PrivateKey
    private val cert: Certificate

    init {
        setApi(Build.VERSION.SDK_INT)
        // Genug Zeit, damit der Nutzer den Dialog "USB-Debugging zulassen?" bestätigen kann
        setTimeout(45, TimeUnit.SECONDS)

        if (keyFile.exists() && certFile.exists()) {
            key = KeyFactory.getInstance("RSA")
                .generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
            cert = certFile.inputStream().use {
                CertificateFactory.getInstance("X.509").generateCertificate(it)
            }
        } else {
            val kpg = KeyPairGenerator.getInstance("RSA").apply { initialize(2048, SecureRandom()) }
            val pair = kpg.generateKeyPair()
            val name = X500Name("CN=Tabulator")
            val now = Date()
            val until = Date(now.time + TimeUnit.DAYS.toMillis(365L * 30))
            val holder = JcaX509v3CertificateBuilder(
                name, BigInteger(64, SecureRandom()), now, until, name, pair.public
            ).build(JcaContentSignerBuilder("SHA256withRSA").build(pair.private))
            key = pair.private
            cert = JcaX509CertificateConverter().getCertificate(holder)

            keyFile.parentFile?.mkdirs()
            keyFile.writeBytes(key.encoded)          // PKCS#8
            certFile.writeBytes(cert.encoded)        // DER
        }
    }

    override fun getPrivateKey(): PrivateKey = key
    override fun getCertificate(): Certificate = cert
    override fun getDeviceName(): String = "Tabulator"

    companion object {
        @Volatile private var instance: TabulatorAdbConnectionManager? = null

        fun get(context: Context): TabulatorAdbConnectionManager =
            instance ?: synchronized(this) {
                instance ?: TabulatorAdbConnectionManager(context.applicationContext).also { instance = it }
            }
    }
}
