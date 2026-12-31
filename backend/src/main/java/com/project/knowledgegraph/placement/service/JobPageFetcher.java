package com.project.knowledgegraph.placement.service;

import com.project.knowledgegraph.common.DependencyException;
import com.project.knowledgegraph.resource.service.WebPageText;
import org.jsoup.Jsoup;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;

/**
 * Reads the text of a job posting on the web. The address comes from a user, so it may only lead to public servers:
 * every host, also of a redirect, is checked before it is connected to, and size and time are limited.
 */
@Component
public class JobPageFetcher {

    private static final int MAX_BYTES = 2_000_000;
    private static final int MAX_REDIRECTS = 3;
    private static final int TIMEOUT_MS = 8_000;

    /** @throws IllegalArgumentException if the address is not acceptable; DependencyException if the page cannot be read */
    public String fetch(String address) {
        URI uri = parse(address);
        try {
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
                    if (status != 200) throw unreadable("The page answered with status " + status);
                    String type = String.valueOf(connection.getContentType()).toLowerCase(java.util.Locale.ROOT);
                    if (!type.startsWith("text/")) throw unreadable("The address does not lead to a web page");
                    try (InputStream in = connection.getInputStream()) {
                        byte[] bytes = in.readNBytes(MAX_BYTES);
                        String text = WebPageText.of(Jsoup.parse(new java.io.ByteArrayInputStream(bytes), null, uri.toString()));
                        if (text.split("\\s+").length < 30) throw unreadable("The page shows almost no text without a browser");
                        return text;
                    }
                } finally {
                    connection.disconnect();
                }
            }
            throw unreadable("The page redirects too often");
        } catch (IOException | IllegalArgumentException e) {
            if (e instanceof IllegalArgumentException wrong) throw wrong;
            throw unreadable("The page could not be reached");
        }
    }

    private static DependencyException unreadable(String why) {
        return new DependencyException(HttpStatus.BAD_GATEWAY, why + ". Paste the text of the job description instead.");
    }

    private static URI parse(String address) {
        try {
            URI uri = new URI(address.trim());
            if (uri.getHost() == null || !("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme())) || uri.getUserInfo() != null
                    || !(uri.getPort() == -1 || uri.getPort() == 80 || uri.getPort() == 443)) {
                throw new IllegalArgumentException("jobUrl has to be a public http(s) address");
            }
            return uri;
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("jobUrl has to be a public http(s) address");
        }
    }

    private static void requirePublic(URI uri) throws UnknownHostException {
        for (InetAddress address : InetAddress.getAllByName(uri.getHost())) {
            if (!isPublic(address)) throw new IllegalArgumentException("jobUrl has to be a public http(s) address");
        }
    }

    static boolean isPublic(InetAddress a) {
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
