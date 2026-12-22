package com.diploma.platform.research.fetch;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;

/**
 * Validates outbound fetch URLs: http/https only, no credentials, no private/metadata targets.
 */
public class SsrfGuard {

    public URI validate(String url) {
        if (url == null || url.isBlank()) {
            throw new SsrfBlockedException("URL is required");
        }
        URI uri;
        try {
            uri = URI.create(url.trim());
        } catch (IllegalArgumentException e) {
            throw new SsrfBlockedException("Invalid URL");
        }
        String scheme = uri.getScheme();
        if (scheme == null
                || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
            throw new SsrfBlockedException("Only http/https URLs are allowed");
        }
        if (uri.getUserInfo() != null) {
            throw new SsrfBlockedException("URL credentials are not allowed");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new SsrfBlockedException("URL host is required");
        }
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(stripIpv6Brackets(host));
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("URL host could not be resolved");
        }
        for (InetAddress address : addresses) {
            if (isBlocked(address)) {
                throw new SsrfBlockedException("URL resolves to a blocked address");
            }
        }
        return uri;
    }

    static boolean isBlocked(InetAddress address) {
        if (address.isAnyLocalAddress()
                || address.isLoopbackAddress()
                || address.isLinkLocalAddress()
                || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return true;
        }
        if (address instanceof Inet6Address inet6) {
            byte[] bytes = inet6.getAddress();
            // Unique local addresses fc00::/7
            if ((bytes[0] & 0xfe) == 0xfc) {
                return true;
            }
        }
        byte[] bytes = address.getAddress();
        return bytes.length == 4
                && (bytes[0] & 0xff) == 169
                && (bytes[1] & 0xff) == 254
                && (bytes[2] & 0xff) == 169
                && (bytes[3] & 0xff) == 254;
    }

    private static String stripIpv6Brackets(String host) {
        if (host.startsWith("[") && host.endsWith("]") && host.length() > 2) {
            return host.substring(1, host.length() - 1);
        }
        return host;
    }
}
