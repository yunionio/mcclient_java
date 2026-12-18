package com.yunionyun.mcp.mcclient.utils;

import javax.net.ssl.*;
import java.security.KeyManagementException;
import java.security.NoSuchAlgorithmException;
import java.security.cert.X509Certificate;

public class LocalSslUtils {
	public LocalSslUtils() {
	}

	/**
	 * Returns a socket factory that trusts every certificate. The returned factory only affects the
	 * connection it is applied to and does not modify the JVM-wide defaults.
	 */
	public static SSLSocketFactory getTrustAllSSLSocketFactory()
			throws NoSuchAlgorithmException, KeyManagementException {
		TrustManager[] trustAllCerts = new TrustManager[]{new miTM()};
		SSLContext sc = SSLContext.getInstance("TLS");
		sc.init(null, trustAllCerts, null);
		return sc.getSocketFactory();
	}

	/**
	 * Returns a hostname verifier that accepts every host. The returned verifier only affects the
	 * connection it is applied to and does not modify the JVM-wide defaults.
	 */
	public static HostnameVerifier getTrustAllHostnameVerifier() {
		return new HostnameVerifier() {
			public boolean verify(String urlHostName, SSLSession session) {
				System.out.println(
						"Warning: URL Host: " + urlHostName + " vs. " + session.getPeerHost());
				return true;
			}
		};
	}

	/**
	 * @deprecated This method disables TLS verification for the whole JVM by changing the global
	 *     {@link HttpsURLConnection} defaults. Use {@link #getTrustAllSSLSocketFactory()} and
	 *     {@link #getTrustAllHostnameVerifier()} on the specific connection instead.
	 */
	@Deprecated
	public static void ignoreSsl() throws KeyManagementException, NoSuchAlgorithmException {
		HttpsURLConnection.setDefaultSSLSocketFactory(getTrustAllSSLSocketFactory());
		HttpsURLConnection.setDefaultHostnameVerifier(getTrustAllHostnameVerifier());
	}

	static class miTM implements TrustManager, javax.net.ssl.X509TrustManager {
		miTM() {
		}

		public X509Certificate[] getAcceptedIssuers() {
			return null;
		}

		public boolean isServerTrusted(X509Certificate[] certs) {
			return true;
		}

		public boolean isClientTrusted(X509Certificate[] certs) {
			return true;
		}

		public void checkServerTrusted(X509Certificate[] certs, String authType)
				throws java.security.cert.CertificateException {
		}

		public void checkClientTrusted(X509Certificate[] certs, String authType)
				throws java.security.cert.CertificateException {
		}
	}
}
