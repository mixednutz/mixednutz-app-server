package net.mixednutz.app.server.security;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.access.AccessDeniedHandlerImpl;
import org.springframework.security.web.csrf.CsrfException;

/**
 * Handles a rejected CSRF token on an ordinary browser form post, which
 * usually means the page was left open until the session expired, by sending
 * the user back to the page they came from with {@value #PARAM}=1. keepAlive.js
 * shows a "your session expired, please try again" message for it.
 * <p>
 * Everything else (AJAX and API requests, and any other access denial) gets
 * the usual 403.
 */
public class CsrfExpiredAccessDeniedHandler implements AccessDeniedHandler {

	private static final Logger LOG = LoggerFactory.getLogger(CsrfExpiredAccessDeniedHandler.class);

	/** Query parameter added to the page the user is sent back to. */
	public static final String PARAM = "sessionExpired";

	private final AccessDeniedHandler defaultHandler = new AccessDeniedHandlerImpl();

	@Override
	public void handle(HttpServletRequest request, HttpServletResponse response,
			AccessDeniedException accessDeniedException) throws IOException, ServletException {

		if (accessDeniedException instanceof CsrfException && isBrowserFormPost(request)) {
			String target = withParam(sameSiteRefererPath(request));
			LOG.info("Rejected CSRF token on {} {} ({}). Redirecting back to {}",
					request.getMethod(), request.getRequestURI(),
					accessDeniedException.getClass().getSimpleName(), target);
			response.sendRedirect(request.getContextPath()+target);
			return;
		}
		defaultHandler.handle(request, response, accessDeniedException);
	}

	/**
	 * A POST of a regular HTML form: not an AJAX call, and a form content type.
	 */
	static boolean isBrowserFormPost(HttpServletRequest request) {
		if (!"POST".equalsIgnoreCase(request.getMethod())) {
			return false;
		}
		if ("XMLHttpRequest".equalsIgnoreCase(request.getHeader("X-Requested-With"))) {
			return false;
		}
		String contentType = request.getContentType();
		return contentType!=null &&
				(contentType.startsWith("application/x-www-form-urlencoded") ||
				 contentType.startsWith("multipart/form-data"));
	}

	/**
	 * Path (and query) of the Referer if it points at this site, otherwise "/".
	 * Only the path is used, so this can't become an open redirect.
	 */
	static String sameSiteRefererPath(HttpServletRequest request) {
		String referer = request.getHeader("Referer");
		if (referer==null) {
			return "/";
		}
		try {
			URI uri = new URI(referer);
			if (uri.getHost()!=null && !uri.getHost().equalsIgnoreCase(request.getServerName())) {
				return "/";
			}
			String path = uri.getRawPath();
			if (path==null || path.isEmpty() || !path.startsWith("/") || path.startsWith("//")) {
				return "/";
			}
			String contextPath = request.getContextPath();
			if (!contextPath.isEmpty() && path.startsWith(contextPath)) {
				path = path.substring(contextPath.length());
			}
			return uri.getRawQuery()!=null ? path+"?"+uri.getRawQuery() : path;
		} catch (URISyntaxException e) {
			return "/";
		}
	}

	static String withParam(String pathAndQuery) {
		if (pathAndQuery.matches(".*[?&]"+PARAM+"=.*")) {
			return pathAndQuery;
		}
		return pathAndQuery+(pathAndQuery.contains("?") ? "&" : "?")+PARAM+"=1";
	}

}
