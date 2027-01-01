package net.mixednutz.app.server.format;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.Locale;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

public class SimpleHtmlCleanerTest {
	
	private final SimpleHtmlCleaner cleaner = new SimpleHtmlCleaner();
	
	@ParameterizedTest
	@ValueSource(strings = {
			"hi<script>alert(1)</script>",
			"hi<SCRIPT SRC=https://evil.example/x.js></SCRIPT>",
			"hi<img src=x onerror=alert(1)>",
			"hi<svg onload=alert(1)>",
			"hi<svg><style><img src=x onerror=alert(1)></style></svg>",
			"hi<math><mtext><table><mglyph><style><!--</style><img title=\"--&gt;&lt;img src=x onerror=alert(1)&gt;\">",
			"hi<b onmouseover=\"alert(1)\">bold</b>",
			"hi<a href=\"javascript:alert(1)\">link</a>",
			"hi<a href=\"JaVa&#09;Script:alert(1)\">link</a>",
			"hi<a href=\"data:text/html,<script>alert(1)</script>\">link</a>",
			"hi<iframe src=\"https://evil.example\"></iframe>",
			"hi<form action=\"https://evil.example\"><input name=\"password\"></form>",
			"hi<style>body{display:none}</style>",
			"hi<div style=\"position:fixed;top:0\" class=\"navbar\" id=\"comments\">over the page</div>"
	})
	public void dangerousHtmlIsRemoved(String html) {
		String result = cleaner.clean(html);
		String tagsOnly = String.join("", result.split("(?s)(^|>)[^<]*")).toLowerCase(Locale.ROOT);
		
		assertEquals("hi", result.substring(0, 2));
		for (String forbidden: new String[] {"<script", "<img", "<svg", "<math", "<iframe", "<form", "<input", "<style",
				"onerror", "onload", "onmouseover", "javascript", "data:", "style=", "class=", "id="}) {
			assertFalse(tagsOnly.contains(forbidden), forbidden+" in "+result);
			assertFalse(result.toLowerCase(Locale.ROOT).contains("<"+forbidden), forbidden+" in "+result);
		}
	}
	
	@ParameterizedTest
	@ValueSource(strings = {
			"<b>bold</b> <i>italic</i> <strike>gone</strike> <u>underlined</u>",
			"first line<br>second line<div>third line</div><div><br></div>",
			"<p>one</p><ul><li>two</li></ul><ol><li>three</li></ol>",
			"just text\nwith a new line"
	})
	public void simpleFormattingIsUnchanged(String html) {
		assertEquals(html, cleaner.clean(html));
	}
	
	@Test
	public void webLinkIsKept() {
		assertEquals("<a href=\"https://example.com/a?b=1&amp;c=2\" rel=\"nofollow noopener ugc\">link</a>", 
				cleaner.clean("<a href=\"https://example.com/a?b=1&amp;c=2\" target=\"_top\">link</a>"));
	}
	
	@Test
	public void pastedEmphasisIsKept() {
		assertEquals("<span><i>italic</i></span> <span><b>bold</b></span> <span>normal</span>", 
				cleaner.clean("<span style=\"color: red; font-style: italic;\">italic</span> "
						+ "<span style=\"font-weight:700\">bold</span> "
						+ "<span style=\"font-style: normal; font-weight: 400\">normal</span>"));
	}
	
	@Test
	public void textIsNotEncodedTwice() {
		String once = cleaner.clean("Tom &amp; Jerry <3 & 1 < 2");
		
		assertEquals("Tom &amp; Jerry &lt;3 &amp; 1 &lt; 2", once);
		assertEquals(once, cleaner.clean(once));
	}
	
	@Test
	public void unclosedTagIsClosed() {
		assertEquals("<div><b>bold</b></div>", cleaner.clean("<div><b>bold"));
	}
	
	@Test
	public void allMarkupIsRemoved() {
		assertEquals("she/her", cleaner.removeMarkup("<b>she</b>/<a href=\"https://example.com\">her</a>"
				+ "<script>alert(1)</script><img src=x onerror=alert(1)>"));
		assertEquals("they/them & friends", cleaner.removeMarkup("they/them & friends"));
		assertNull(cleaner.removeMarkup(null));
	}
	
	@Test
	public void nothingToClean() {
		assertNull(cleaner.clean(null));
		assertEquals("", cleaner.clean(""));
	}

}
