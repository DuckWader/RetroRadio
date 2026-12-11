package app.retroradio;

import android.content.Context;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/**
 * GitHub's current chain uses roots that are not present in older Android system
 * stores. Trust the normal system CAs plus a small bundled set of public roots.
 * Host name verification stays enabled.
 */
final class IndexTls {
    private static SSLContext context;

    private IndexTls() {}

    static HttpURLConnection open(Context app, URL url) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(30000);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("User-Agent", VizzedCatalog.USER_AGENT);
        connection.setRequestProperty("Accept", "application/json, application/octet-stream");
        if (connection instanceof HttpsURLConnection) {
            ((HttpsURLConnection) connection).setSSLSocketFactory(ssl(app).getSocketFactory());
        }
        return connection;
    }

    private static synchronized SSLContext ssl(Context app) throws Exception {
        if (context != null) return context;
        TrustManagerFactory system = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        system.init((KeyStore) null);
        X509TrustManager systemManager = manager(system.getTrustManagers());

        KeyStore roots = KeyStore.getInstance(KeyStore.getDefaultType());
        roots.load(null, null);
        CertificateFactory factory = CertificateFactory.getInstance("X.509");
        try (InputStream in = app.getAssets().open("github-roots.pem")) {
            Collection<? extends Certificate> certificates = factory.generateCertificates(in);
            int index = 0;
            for (Certificate certificate : certificates) roots.setCertificateEntry("root-" + index++, certificate);
        }
        TrustManagerFactory extra = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        extra.init(roots);
        X509TrustManager extraManager = manager(extra.getTrustManagers());

        SSLContext created = SSLContext.getInstance("TLS");
        created.init(null, new TrustManager[]{new Combined(systemManager, extraManager)}, null);
        context = created;
        return context;
    }

    private static X509TrustManager manager(TrustManager[] managers) throws Exception {
        for (TrustManager manager : managers) if (manager instanceof X509TrustManager) return (X509TrustManager) manager;
        throw new CertificateException("No X.509 trust manager");
    }

    private static final class Combined implements X509TrustManager {
        private final X509TrustManager[] managers;

        Combined(X509TrustManager... managers) { this.managers = managers; }

        @Override public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            check(chain, authType, true);
        }

        @Override public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            check(chain, authType, false);
        }

        private void check(X509Certificate[] chain, String authType, boolean client) throws CertificateException {
            CertificateException failure = null;
            for (X509TrustManager manager : managers) {
                try {
                    if (client) manager.checkClientTrusted(chain, authType);
                    else manager.checkServerTrusted(chain, authType);
                    return;
                } catch (CertificateException error) {
                    failure = error;
                }
            }
            throw failure == null ? new CertificateException("Untrusted certificate") : failure;
        }

        @Override public X509Certificate[] getAcceptedIssuers() {
            List<X509Certificate> result = new ArrayList<>();
            for (X509TrustManager manager : managers) {
                for (X509Certificate certificate : manager.getAcceptedIssuers()) result.add(certificate);
            }
            return result.toArray(new X509Certificate[0]);
        }
    }
}
