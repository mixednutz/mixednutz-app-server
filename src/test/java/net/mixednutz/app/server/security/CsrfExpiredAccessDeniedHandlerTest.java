package net.mixednutz.app.server.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.csrf.DefaultCsrfToken;
import org.springframework.security.web.csrf.InvalidCsrfTokenException;
import org.springframework.security.web.csrf.MissingCsrfTokenException;

public class CsrfExpiredAccessDeniedHandlerTest {

	private final CsrfExpiredAccessDeniedHandler handler = new CsrfExpiredAccessDeniedHandler();

	private static final String CHAPTER = "/someone/series/1/a-series/chapter/2/a-chapter";

	private static MockHttpServletRequest formPost(String referer) {
		MockHttpServletRequest request = new MockHttpServletRequest("POST", CHAPTER+"/comment/3");
		request.setServerName("www.example.com");
		request.setContentType("application/x-www-form-urlencoded");
		if (referer!=null) {
			request.addHeader("Referer", referer);
		}
		return request;
	}

	private static InvalidCsrfTokenException invalidToken() {
		return new InvalidCsrfTokenException(new DefaultCsrfToken("X-CSRF-TOKEN", "_csrf", "expected"), "stale");
	}

	@Test
	public void staleTokenOnFormPostRedirectsBackToReferer() throws Exception {
		MockHttpServletResponse response = new MockHttpServletResponse();
		handler.handle(formPost("https://www.example.com"+CHAPTER), response, invalidToken());

		assertEquals(302, response.getStatus());
		assertEquals(CHAPTER+"?sessionExpired=1", response.getRedirectedUrl());
	}

	@Test
	public void keepsExistingQueryAndAddsParamOnce() throws Exception {
		MockHttpServletResponse response = new MockHttpServletResponse();
		handler.handle(formPost("https://www.example.com"+CHAPTER+"?page=2"), response, new MissingCsrfTokenException(null));
		assertEquals(CHAPTER+"?page=2&sessionExpired=1", response.getRedirectedUrl());

		response = new MockHttpServletResponse();
		handler.handle(formPost("https://www.example.com"+CHAPTER+"?sessionExpired=1"), response, invalidToken());
		assertEquals(CHAPTER+"?sessionExpired=1", response.getRedirectedUrl());
	}

	@Test
	public void multipartFormPostIsHandledToo() throws Exception {
		MockHttpServletRequest request = formPost("https://www.example.com/someone/edit");
		request.setContentType("multipart/form-data; boundary=x");
		MockHttpServletResponse response = new MockHttpServletResponse();
		handler.handle(request, response, invalidToken());
		assertEquals("/someone/edit?sessionExpired=1", response.getRedirectedUrl());
	}

	@Test
	public void otherSiteOrMissingRefererGoesHome() throws Exception {
		MockHttpServletResponse response = new MockHttpServletResponse();
		handler.handle(formPost("https://evil.example.org/phish"), response, invalidToken());
		assertEquals("/?sessionExpired=1", response.getRedirectedUrl());

		response = new MockHttpServletResponse();
		handler.handle(formPost(null), response, invalidToken());
		assertEquals("/?sessionExpired=1", response.getRedirectedUrl());

		response = new MockHttpServletResponse();
		handler.handle(formPost("//evil.example.org/x"), response, invalidToken());
		assertEquals("/?sessionExpired=1", response.getRedirectedUrl());
	}

	@Test
	public void ajaxAndApiRequestsStillGet403() throws Exception {
		MockHttpServletRequest ajax = formPost("https://www.example.com"+CHAPTER);
		ajax.addHeader("X-Requested-With", "XMLHttpRequest");
		MockHttpServletResponse response = new MockHttpServletResponse();
		handler.handle(ajax, response, invalidToken());
		assertEquals(403, response.getStatus());
		assertNull(response.getRedirectedUrl());

		MockHttpServletRequest json = formPost("https://www.example.com"+CHAPTER);
		json.setContentType("application/json");
		response = new MockHttpServletResponse();
		handler.handle(json, response, invalidToken());
		assertEquals(403, response.getStatus());
	}

	@Test
	public void otherAccessDenialsStillGet403() throws Exception {
		MockHttpServletResponse response = new MockHttpServletResponse();
		handler.handle(formPost("https://www.example.com"+CHAPTER), response,
				new AccessDeniedException("That's not yours to edit!"));
		assertEquals(403, response.getStatus());
		assertNull(response.getRedirectedUrl());
	}

}
