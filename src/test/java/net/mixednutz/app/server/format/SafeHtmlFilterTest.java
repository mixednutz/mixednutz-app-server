package net.mixednutz.app.server.format;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Attribute;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import net.mixednutz.app.server.manager.ExternalContentManager;

public class SafeHtmlFilterTest {
	
	private static final Set<String> FORBIDDEN_TAGS = Set.of("script", "iframe", "object", "embed", "form", "input", 
			"button", "textarea", "select", "style", "link", "meta", "base", "svg", "math", "template", "noscript");
	
	private final SafeHtmlFilter filter = new SafeHtmlFilter();
	private ExternalContentManager contentManager;
	
	@BeforeEach
	public void setup() {
		contentManager = mock(ExternalContentManager.class);
		when(contentManager.deriveSourceType(anyString())).thenReturn(Optional.empty());
	}
	
	@ParameterizedTest
	@ValueSource(strings = {
			"<script>alert(1)</script>",
			"<scr<script>ipt>alert(1)</scr</script>ipt>",
			"<img src=x onerror=alert(1)>",
			"<img src=\"javascript:alert(1)\">",
			"<p onclick=\"alert(1)\" ONMOUSEOVER=alert(1)>text</p>",
			"<svg onload=alert(1)><script>alert(1)</script></svg>",
			"<svg><style><img src=x onerror=alert(1)></style></svg>",
			"<math><mtext><table><mglyph><style><!--</style><img title=\"--&gt;&lt;img src=x onerror=alert(1)&gt;\">",
			"<noscript><p title=\"</noscript><img src=x onerror=alert(1)>\">",
			"<a href=\"javascript:alert(1)\">link</a>",
			"<a href=\" JaVa&#09;Script:alert(1)\">link</a>",
			"<a href=\"&#1;javascript:alert(1)\">link</a>",
			"<a href=\"java\nscript:alert(1)\">link</a>",
			"<a href=\"vbscript:x\">link</a>",
			"<a href=\"data:text/html,<script>alert(1)</script>\">link</a>",
			"<iframe src=\"https://evil.example\" srcdoc=\"<script>alert(1)</script>\"></iframe>",
			"<object data=\"https://evil.example/x.swf\"></object><embed src=\"https://evil.example/x.swf\">",
			"<form action=\"https://evil.example\"><input name=\"password\"><button formaction=\"javascript:alert(1)\">ok</button></form>",
			"<style>body{display:none}</style><link rel=\"stylesheet\" href=\"https://evil.example/x.css\">",
			"<base href=\"https://evil.example/\"><meta http-equiv=\"refresh\" content=\"0;url=https://evil.example\">",
			"<div class=\"navbar-fixed-top\" id=\"comments\" name=\"page\">over the page</div>",
			"<div class=\"oembed\" data-sourceType=\"x\" data-sourceId=\"https://evil.example\">x</div>",
			// A url that the next filter would replace, breaking the attribute
			"<p title=\"\nhttps://evil.example\n<img src=x onerror=alert(1)>\">text</p>",
			"<p title=\"<div>https://evil.example</div><img src=x onerror=alert(1)>\">text</p>",
			"<p title=\"<br>https://evil.example<br> onmouseover=alert(1) x=\">text</p>",
			"<img alt='\nhttps://evil.example\n\" onerror=alert(1) x=\"' src=x>",
			"<a href=\"https://a.example/\nhttps://evil.example\n<img src=x onerror=alert(1)>\">text</a>"
	})
	public void harmfulHtmlIsRemoved(String html) {
		assertHarmless(filter.filter(html));
		assertHarmless(new OembedFilter(contentManager).filter(filter.filter(html)));
		when(contentManager.deriveSourceType(anyString())).thenReturn(Optional.of("youtube"));
		assertHarmless(new OembedFilter(contentManager).filter(filter.filter(html)));
	}
	
	private void assertHarmless(String html) {
		for (Element element: Jsoup.parseBodyFragment(html).body().getAllElements()) {
			assertFalse(FORBIDDEN_TAGS.contains(element.normalName()), html);
			for (Attribute attribute: element.attributes()) {
				String name = attribute.getKey().toLowerCase(Locale.ROOT);
				assertFalse(name.startsWith("on") || Set.of("id", "name", "srcdoc", "formaction").contains(name), html);
				if (Set.of("href", "src").contains(name)) {
					String url = attribute.getValue().replaceAll("[\\x00-\\x20]", "").toLowerCase(Locale.ROOT);
					assertFalse(url.startsWith("javascript:") || url.startsWith("vbscript:") 
							|| url.startsWith("data:text"), html);
				}
			}
			assertTrue(!element.hasClass("navbar-fixed-top"), html);
			assertFalse(element.attr("data-sourceid").contains("evil") && html.contains(">x</div>"), html);
		}
	}
	
	@ParameterizedTest
	@ValueSource(strings = {
			"<h1>Title</h1><h2 dir=\"ltr\">Chapter</h2><p>one<br>two</p><hr>",
			"<p dir=\"ltr\" style=\"line-height:1.38;margin-top:0pt;margin-bottom:0pt;\" role=\"presentation\">text</p>",
			"<span style=\"font-size: 11pt; font-family: Arial, sans-serif; color: rgb(0, 0, 0); background-color: "
					+ "transparent; font-style: italic; font-variant-position: normal; white-space: pre-wrap\">text</span>",
			"<font face=\"Times New Roman\" color=\"#ff0000\" size=\"5\">text</font><div align=\"center\">middle</div>",
			"<blockquote style=\"margin: 0 0 0 40px; border: none; padding: 0px;\">quote</blockquote>",
			"<table style=\"border-collapse:collapse\"><colgroup><col width=\"100\"></colgroup><tbody><tr><td colspan=\"2\">x</td></tr></tbody></table>",
			"<ul><li aria-level=\"1\">one</li></ul><ol start=\"3\"><li>two</li></ol>",
			"<img src=\"https://example.com/a.png\" alt=\"a\" width=\"100\"><img src=\"/photos/b.png\"><img src=\"c.png\">",
			"<img src=\"data:image/png;base64,iVBORw0KGgo=\">",
			"Tom &amp; Jerry &lt;3\nnext line&nbsp;",
			"caf\u00e9 \uD83D\uDE00 \u201cquoted\u201d"
	})
	public void formattingIsUnchanged(String html) {
		assertEquals(html, filter.filter(html));
	}
	
	@ParameterizedTest
	@ValueSource(strings = {"https://example.com/a?b=1&amp;c=2", "mailto:me@example.com", "/other/post", "page", "#notes"})
	public void linkIsKept(String href) {
		assertEquals("<a href=\""+href+"\" target=\"_blank\" rel=\"noopener noreferrer\">link</a>",
				filter.filter("<a href=\""+href+"\" target=\"_blank\">link</a>"));
	}
	
	@ParameterizedTest
	@ValueSource(strings = {
			"position:fixed", "POSITION : absolute", "pos\\69tion:fixed", "/**/position:fixed", "/*;*/position:fixed", 
			"z-index:9999", "top:0", "transform:scale(99)", "margin-top:-900px", "margin: 0 -50px", "margin:calc(0px - 9px)",
			"background:url(https://evil.example/x.png)", "background:u\\72l(https://evil.example)", 
			"background-image:url(javascript:alert(1))", "width:expression(alert(1))", "behavior:url(x.htc)", 
			"-moz-binding:url(x)", "font-family:&quot;a;position:fixed&quot;"
	})
	public void onlyTheHarmfulStyleIsRemoved(String style) {
		String result = filter.filter("<p style=\"color:red;"+style+"\">text</p>").toLowerCase(Locale.ROOT);
		
		assertTrue(result.startsWith("<p style=\"color:red"), result);
		for (String harmful: new String[] {"position", "url", "z-index", "top:", "transform", "margin", "expression", 
				"behavior", "binding", "\\"}) {
			assertFalse(result.contains(harmful), result);
		}
	}
	
	@Test
	public void emptyStyleIsRemoved() {
		assertEquals("<p>text</p>", filter.filter("<p style=\"position:fixed\">text</p>"));
	}
	
	@Test
	public void filteringTwiceChangesNothing() {
		String once = filter.filter("<p style='position:fixed;color:red'>Tom & Jerry <3 <a href='/x'>x</a><b>open");
		
		assertEquals(once, filter.filter(once));
	}
	
	@Test
	public void urlOnItsOwnLineStillBecomesALink() {
		when(contentManager.deriveSourceType("https://youtube.com/watch?v=1")).thenReturn(Optional.of("youtube"));
		
		String result = new OembedFilter(contentManager).filter(filter.filter(
				"<div>https://youtube.com/watch?v=1</div>text<br>https://example.com<br>"));
		
		assertTrue(result.contains("<div class=\"oembed\" data-sourceType=\"youtube\""), result);
		assertTrue(result.contains("<a target=\"_blank\" rel=\"noopener noreferrer\" href=\"https://example.com\">"), result);
	}
	
	@Test
	public void nothingToFilter() {
		assertNull(filter.filter(null));
		assertEquals("", filter.filter(""));
	}
	
	@Test
	public void runsBeforeTheOtherFilters() {
		try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
			context.registerBean(ExternalContentManager.class, () -> contentManager);
			context.register(OembedFilter.class, SafeHtmlFilter.class, Filters.class);
			context.refresh();
			
			List<HtmlFilter> filters = context.getBean(Filters.class).filters;
			assertEquals(2, filters.size());
			assertInstanceOf(SafeHtmlFilter.class, filters.get(0));
		}
	}
	
	static class Filters {
		@Autowired
		List<HtmlFilter> filters;
	}

}
