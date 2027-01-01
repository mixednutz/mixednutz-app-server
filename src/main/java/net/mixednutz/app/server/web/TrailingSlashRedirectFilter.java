package net.mixednutz.app.server.web;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Permanently redirects a GET or HEAD for a path ending in "/" (other than the
 * root) to the same path without it, keeping the query string. Spring MVC up to
 * 5.3 matched "/x/" to "/x" by itself; Spring 6 does not, so links and feed
 * subscriptions with a trailing slash would otherwise become 404s.
 * <p>
 * Paths starting with "//" are left alone: the redirect would be read as a
 * link to another host, and Spring Security's firewall rejects them anyway.
 */
public class TrailingSlashRedirectFilter extends OncePerRequestFilter {

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
			FilterChain filterChain) throws ServletException, IOException {

		String path = request.getRequestURI();
		if (isRedirectable(request.getMethod(), path)) {
			String target = stripTrailingSlashes(path);
			if (request.getQueryString() != null) {
				target = target + "?" + request.getQueryString();
			}
			response.setStatus(HttpServletResponse.SC_MOVED_PERMANENTLY);
			response.setHeader(HttpHeaders.LOCATION, target);
			return;
		}
		filterChain.doFilter(request, response);
	}

	private static boolean isRedirectable(String method, String path) {
		return ("GET".equals(method) || "HEAD".equals(method))
				&& path != null
				&& path.length() > 1
				&& path.endsWith("/")
				&& !path.startsWith("//");
	}

	private static String stripTrailingSlashes(String path) {
		int end = path.length();
		while (end > 1 && path.charAt(end - 1) == '/') {
			end--;
		}
		return path.substring(0, end);
	}

}
