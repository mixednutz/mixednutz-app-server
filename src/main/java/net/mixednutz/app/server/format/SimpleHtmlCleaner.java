package net.mixednutz.app.server.format;

import java.util.ArrayList;
import java.util.Locale;
import java.util.regex.Pattern;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.safety.Cleaner;
import org.jsoup.safety.Safelist;
import org.springframework.stereotype.Component;

/**
 * Makes the HTML of comments and profiles safe to show. They can be written by
 * anyone who signs up, so only simple formatting is kept: scripts, event
 * handlers, images, styles and links that are not http(s) are removed.
 * 
 * The text is cleaned when it is shown, not when it is saved, so what is
 * already in the database is covered too.
 * 
 * This is deliberately not a {@link HtmlFilter}: every HtmlFilter bean is also
 * applied to the body of posts, where the author may use any HTML.
 */
@Component("simpleHtmlCleaner")
public class SimpleHtmlCleaner {
	
	private static final Pattern ITALIC = Pattern.compile("(^|[;\\s])font-style\\s*:\\s*(italic|oblique)");
	private static final Pattern BOLD = Pattern.compile("(^|[;\\s])font-weight\\s*:\\s*(bold|[6-9]00)");
	
	private final Cleaner cleaner = new Cleaner(new Safelist()
			.addTags("a", "b", "blockquote", "br", "code", "del", "div", "em", "i", "li", "ol", 
					"p", "pre", "s", "small", "span", "strike", "strong", "sub", "sup", "u", "ul")
			.addAttributes("a", "href")
			.addProtocols("a", "href", "http", "https")
			.addEnforcedAttribute("a", "rel", "nofollow noopener ugc"));
	
	/**
	 * @param html text as it was saved, may be null
	 * @return HTML that is safe to put in a page, null if html is null
	 */
	public String clean(String html) {
		if (html==null) {
			return null;
		}
		Document dirty = Jsoup.parseBodyFragment(html);
		keepPastedEmphasis(dirty);
		
		Document clean = cleaner.clean(dirty);
		//Don't add line breaks or indents that the text didn't have
		clean.outputSettings().prettyPrint(false);
		return clean.body().html();
	}
	
	/**
	 * For text that may not have any formatting.
	 * 
	 * @param html text as it was entered or saved, may be null
	 * @return the text without tags, null if html is null. This is plain text,
	 * not HTML, so it still has to be escaped when it is shown.
	 */
	public String removeMarkup(String html) {
		if (html==null) {
			return null;
		}
		return Jsoup.parseBodyFragment(html).text();
	}
	
	/**
	 * Text pasted from a word processor is made bold or italic by a style, which
	 * doesn't survive the cleaning. Use tags instead.
	 */
	private void keepPastedEmphasis(Document document) {
		for (Element span: document.select("span[style]")) {
			String style = span.attr("style").toLowerCase(Locale.ROOT);
			if (ITALIC.matcher(style).find()) {
				wrapContents(span, "i");
			}
			if (BOLD.matcher(style).find()) {
				wrapContents(span, "b");
			}
		}
	}
	
	private void wrapContents(Element element, String tagName) {
		Element wrapper = new Element(tagName);
		wrapper.insertChildren(0, new ArrayList<>(element.childNodes()));
		element.appendChild(wrapper);
	}

}
