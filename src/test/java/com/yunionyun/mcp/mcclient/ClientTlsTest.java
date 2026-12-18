package com.yunionyun.mcp.mcclient;

import com.alibaba.fastjson.JSONObject;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.ClassRule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLSocketFactory;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** Regression tests for the Client inSecure TLS handling. */
public class ClientTlsTest {
	@ClassRule public static final TemporaryFolder TMP = new TemporaryFolder();

	private static HttpsServer server;
	private static int port;
	private static final AtomicInteger requests = new AtomicInteger();

	private SSLSocketFactory originalSocketFactory;
	private HostnameVerifier originalHostnameVerifier;

	@BeforeClass
	public static void startServer() throws Exception {
		File keyStoreFile = new File(TMP.getRoot(), "untrusted-loopback.p12");
		String keytool = System.getProperty("java.home")
				+ File.separator + "bin" + File.separator + "keytool"
				+ (System.getProperty("os.name").toLowerCase().contains("win") ? ".exe" : "");
		Process process = new ProcessBuilder(
				keytool, "-genkeypair", "-alias", "loopback", "-keyalg", "RSA", "-keysize", "2048",
				"-storetype", "PKCS12", "-keystore", keyStoreFile.getAbsolutePath(),
				"-storepass", "changeit",
				"-dname", "CN=untrusted-wrong-domain.invalid, O=Loopback-QA-Untrusted",
				"-validity", "365")
				.redirectErrorStream(true)
				.start();
		ByteArrayOutputStream keytoolOutput = new ByteArrayOutputStream();
		byte[] buffer = new byte[1024];
		int read;
		while ((read = process.getInputStream().read(buffer)) != -1) {
			keytoolOutput.write(buffer, 0, read);
		}
		assertEquals("keytool failed: " + keytoolOutput.toString("UTF-8"), 0, process.waitFor());

		KeyStore keyStore = KeyStore.getInstance("PKCS12");
		try (FileInputStream in = new FileInputStream(keyStoreFile)) {
			keyStore.load(in, "changeit".toCharArray());
		}
		KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
		kmf.init(keyStore, "changeit".toCharArray());
		SSLContext context = SSLContext.getInstance("TLS");
		context.init(kmf.getKeyManagers(), null, null);

		server = HttpsServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		server.setHttpsConfigurator(new HttpsConfigurator(context));
		server.createContext("/", exchange -> {
			requests.incrementAndGet();
			byte[] body = "{\"status\":\"OK\"}".getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().set("Content-Type", "application/json");
			exchange.sendResponseHeaders(200, body.length);
			try (OutputStream os = exchange.getResponseBody()) {
				os.write(body);
			}
		});
		server.start();
		port = server.getAddress().getPort();
	}

	@AfterClass
	public static void stopServer() {
		server.stop(0);
	}

	@Before
	public void saveDefaults() {
		originalSocketFactory = HttpsURLConnection.getDefaultSSLSocketFactory();
		originalHostnameVerifier = HttpsURLConnection.getDefaultHostnameVerifier();
	}

	@After
	public void restoreDefaults() {
		HttpsURLConnection.setDefaultSSLSocketFactory(originalSocketFactory);
		HttpsURLConnection.setDefaultHostnameVerifier(originalHostnameVerifier);
	}

	@Test
	public void strictClientRejectsUntrustedCertificateAndLeavesJvmDefaultsAlone() throws Exception {
		Client client = new Client(url("/v3"), 5, false, false);
		requests.set(0);

		try {
			client.rowBaseUrlRequest(url(""), "token", "GET", "/servers", null, null);
			fail("strict client must reject an untrusted certificate");
		} catch (Exception expected) {
			assertTrue("expected SSLHandshakeException, got " + expected,
					hasCause(expected, SSLHandshakeException.class));
		}

		assertEquals("no request may reach an untrusted peer", 0, requests.get());
		assertSame(originalSocketFactory, HttpsURLConnection.getDefaultSSLSocketFactory());
		assertSame(originalHostnameVerifier, HttpsURLConnection.getDefaultHostnameVerifier());
		assertTrue("JVM default TLS verification must stay enabled",
				standardDefaultConnectionRejects());
	}

	@Test
	public void insecureClientIsScopedToItsOwnConnections() throws Exception {
		Client insecure = new Client(url("/v3"), 5, false, true);
		requests.set(0);

		JSONObject response =
				insecure.rowBaseUrlRequest(url(""), "token", "GET", "/servers", null, null);
		assertEquals("OK", response.getString("status"));
		assertEquals(1, requests.get());
		assertSame(originalSocketFactory, HttpsURLConnection.getDefaultSSLSocketFactory());
		assertSame(originalHostnameVerifier, HttpsURLConnection.getDefaultHostnameVerifier());
		assertTrue("insecure client must not disable other connections' TLS verification",
				standardDefaultConnectionRejects());

		Client strict = new Client(url("/v3"), 5, false, false);
		try {
			strict.rowBaseUrlRequest(url(""), "token", "GET", "/servers", null, null);
			fail("strict client must not inherit an insecure client's opt-out");
		} catch (Exception expected) {
			assertTrue(hasCause(expected, SSLHandshakeException.class));
		}
	}

	private static String url(String path) {
		return "https://127.0.0.1:" + port + path;
	}

	private static boolean standardDefaultConnectionRejects() {
		HttpsURLConnection connection = null;
		try {
			connection = (HttpsURLConnection) new URL(url("/unrelated")).openConnection(Proxy.NO_PROXY);
			connection.setConnectTimeout(5000);
			connection.setReadTimeout(5000);
			connection.getResponseCode();
			return false;
		} catch (IOException expected) {
			return hasCause(expected, SSLHandshakeException.class);
		} finally {
			if (connection != null) {
				connection.disconnect();
			}
		}
	}

	private static boolean hasCause(Throwable error, Class<? extends Throwable> type) {
		Throwable current = error;
		while (current != null) {
			if (type.isInstance(current)) {
				return true;
			}
			current = current.getCause();
		}
		return false;
	}
}
