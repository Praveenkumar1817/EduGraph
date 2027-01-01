package com.project.knowledgegraph.resource.service;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.Locale;

/**
 * Reads a web page whose address comes from a user. It may only lead to public servers: every host, also of a
 * redirect, is checked before it is connected to, and size and time are limited.
 */
@Component
public class PublicPageFetcher {

    private static final int MAX_BYTES = 5_000_000;
    private static final int MAX_REDIRECTS = 3;
    private static final int TIMEOUT_MS = 8_000;
    private static final String NOT_PUBLIC = "This has to be a public http(s) address";

    /**
     * @throws IllegalArgumentException if the address is not acceptable
     * @throws IOException              if the page cannot be read; the message says why
     */
    public Document fetch(String address) throws IOException {
        URI uri = parse(address);
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            requirePublic(uri);
            HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 (compatible; EduGraph)");
            connection.setRequestProperty("Accept", "text/html,text/plain");
            try {
                int status = connection.getResponseCode();
                if (status >= 300 && status < 400 && connection.getHeaderField("Location") != null) {
                    uri = parse(uri.resolve(connection.getHeaderField("Location")).toString());
                    continue;
                }
                if (status != 200) throw new IOException("The page answered with status " + status);
                String type = String.valueOf(connection.getContentType()).toLowerCase(Locale.ROOT);
                if (!type.startsWith("text/") && !type.startsWith("application/xhtml")) throw new IOException("The address does not lead to a web page");
                try (InputStream in = connection.getInputStream()) {
                    return Jsoup.parse(new ByteArrayInputStream(in.readNBytes(MAX_BYTES)), null, uri.toString());
                }
            } finally {
                connection.disconnect();
            }
        }
        throw new IOException("The page redirects too often");
    }

    private static URI parse(String address) {
        try {
            URI uri = new URI(address.trim());
            if (uri.getHost() == null || !("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme())) || uri.getUserInfo() != null
                    || !(uri.getPort() == -1 || uri.getPort() == 80 || uri.getPort() == 443)) {
                throw new IllegalArgumentException(NOT_PUBLIC);
            }
            return uri;
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException(NOT_PUBLIC);
        }
    }

    private static void requirePublic(URI uri) throws UnknownHostException {
        for (InetAddress address : InetAddress.getAllByName(uri.getHost())) {
            if (!isPublic(address)) throw new IllegalArgumentException(NOT_PUBLIC);
        }
    }

    public static boolean isPublic(InetAddress a) {
        if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress() || a.isMulticastAddress()) return false;
        byte[] b = a.getAddress();
        if (a instanceof Inet4Address) {
            int first = b[0] & 0xff, second = b[1] & 0xff;
            return !(first == 0 || first >= 240 || (first == 100 && second >= 64 && second < 128) || (first == 192 && second == 0) || (first == 198 && (second == 18 || second == 19)));
        }
        // fc00::/7 is private, 64:ff9b::/96 and 2002::/16 can wrap a private IPv4 address
        return a instanceof Inet6Address && (b[0] & 0xfe) != 0xfc && !(b[0] == 0 && b[1] == 0x64) && !(b[0] == 0x20 && b[1] == 0x02);
    }
}
