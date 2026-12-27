package net.mixednutz.app.server.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

public class TrailingSlashRedirectFilterTest {

	private final TrailingSlashRedirectFilter filter = new TrailingSlashRedirectFilter();

	private MockHttpServletResponse run(String method, String uri, String query, MockFilterChain chain) throws Exception {
		MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
		request.setQueryString(query);
		MockHttpServletResponse response = new MockHttpServletResponse();
		filter.doFilter(request, response, chain);
		return response;
	}

	private void assertRedirect(String method, String uri, String query, String expectedLocation) throws Exception {
		MockFilterChain chain = new MockFilterChain();
		MockHttpServletResponse response = run(method, uri, query, chain);
		assertEquals(301, response.getStatus());
		assertEquals(expectedLocation, response.getHeader("Location"));
		assertNull(chain.getRequest(), "the request must not reach the application");
	}

	private void assertPassedOn(String method, String uri) throws Exception {
		MockFilterChain chain = new MockFilterChain();
		MockHttpServletResponse response = run(method, uri, null, chain);
		assertEquals(200, response.getStatus());
		assertNull(response.getHeader("Location"));
		assertNotNull(chain.getRequest(), "the request must reach the application");
	}

	@Test
	public void redirectsTrailingSlash() throws Exception {
		assertRedirect("GET", "/rss/", null, "/rss");
		assertRedirect("HEAD", "/Emily/series/3/masquerades-101/", null, "/Emily/series/3/masquerades-101");
	}

	@Test
	public void keepsQueryString() throws Exception {
		assertRedirect("GET", "/Emily/journal/2026/12/24/happy-holidays/", "utm_source=bsky&a=b",
				"/Emily/journal/2026/12/24/happy-holidays?utm_source=bsky&a=b");
	}

	@Test
	public void stripsEverySlashAtTheEnd() throws Exception {
		assertRedirect("GET", "/rss//", null, "/rss");
	}

	@Test
	public void leavesOtherRequestsAlone() throws Exception {
		assertPassedOn("GET", "/");
		assertPassedOn("GET", "/rss");
		assertPassedOn("POST", "/Emily/edit/");
		assertPassedOn("GET", "//evil.example/");
	}

}
