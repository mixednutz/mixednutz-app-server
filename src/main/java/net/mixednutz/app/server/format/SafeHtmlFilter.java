package net.mixednutz.app.server.format;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Attribute;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.safety.Cleaner;
import org.jsoup.safety.Safelist;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Lets authors use HTML in their posts, but removes what can harm a reader:
 * scripts, event handlers, forms, frames and styles that cover the page.
 * Formatting, tables, links and images are kept.
 * 
 * Only what is listed here is kept, so new browser features aren't a risk.
 * The text is cleaned when it is shown, the database keeps the original.
 * 
 * Has to be the first filter: the others add HTML of their own, like the
 * embeds of {@link OembedFilter}, that would be removed here.
 * 
 * @see SimpleHtmlCleaner for comments, where less is allowed
 */
@Component("safeHtmlFilter")
@Order(Ordered.HIGHEST_PRECEDENCE)
public class SafeHtmlFilter implements HtmlFilter {
	
	/** Only used to recognize relative links, they are not changed. */
	private static final String BASE_URI = "https://localhost/";
	
	private static final Set<String> STYLES = Set.of(
			"background", "background-color", "border-collapse", "border-radius", "border-spacing", 
			"box-sizing", "clear", "color", "direction", "display", "float", "height", "letter-spacing", 
			"line-height", "max-height", "max-width", "min-height", "min-width", "opacity", "overflow", 
			"overflow-wrap", "quotes", "tab-size", "unicode-bidi", "vertical-align", "width", "word-break", 
			"word-spacing", "word-wrap", "writing-mode");
	
	/** Names of styles that start with one of these, like margin-left */
	private static final Pattern STYLE_GROUPS = Pattern.compile(
			"(border|column|font|list-style|margin|padding|text|white-space|-webkit-text)(-[a-z]+)*");
	
	/** Styles that load something, or are written to get around this filter */
	private static final Pattern UNSAFE_STYLE_VALUE = Pattern.compile(
			"[\\\\<>{}@]|/\\*|(url|image|image-set|expression)\\s*\\(|javascript:", Pattern.CASE_INSENSITIVE);
	
	private static final Pattern NEGATIVE = Pattern.compile("-\\s*[\\d.]|calc", Pattern.CASE_INSENSITIVE);
	
	private final Cleaner cleaner = new Cleaner(new Safelist()
			.addTags("a", "abbr", "address", "article", "aside", "b", "bdi", "bdo", "big", "blockquote", "br", 
					"caption", "center", "cite", "code", "col", "colgroup", "dd", "del", "details", "dfn", "div", 
					"dl", "dt", "em", "figcaption", "figure", "font", "footer", "h1", "h2", "h3", "h4", "h5", "h6", 
					"header", "hr", "i", "img", "ins", "kbd", "li", "mark", "ol", "p", "pre", "q", "rp", "rt", 
					"ruby", "s", "samp", "section", "small", "span", "strike", "strong", "sub", "summary", "sup", 
					"table", "tbody", "td", "tfoot", "th", "thead", "time", "tr", "tt", "u", "ul", "var", "wbr")
			.addAttributes(":all", "align", "aria-label", "aria-level", "dir", "lang", "role", "style", "title", "valign")
			.addAttributes("a", "href", "target")
			.addAttributes("col", "span", "width")
			.addAttributes("colgroup", "span", "width")
			.addAttributes("details", "open")
			.addAttributes("font", "color", "face", "size")
			.addAttributes("hr", "size", "width")
			.addAttributes("img", "src", "alt", "height", "width")
			.addAttributes("li", "value")
			.addAttributes("ol", "reversed", "start", "type")
			.addAttributes("table", "bgcolor", "border", "cellpadding", "cellspacing", "summary", "width")
			.addAttributes("td", "bgcolor", "colspan", "height", "rowspan", "width")
			.addAttributes("th", "bgcolor", "colspan", "height", "rowspan", "scope", "width")
			.addAttributes("time", "datetime")
			.addAttributes("tr", "bgcolor")
			.addAttributes("ul", "type")
			.addProtocols("a", "href", "http", "https", "mailto")
			//The editor puts an image that is dropped in the text in a data url
			.addProtocols("img", "src", "http", "https", "data")
			.addEnforcedAttribute("a", "rel", "noopener noreferrer")
			.preserveRelativeLinks(true));
	
	@Override
	public String filter(String html) {
		if (html==null) {
			return null;
		}
		Document clean = cleaner.clean(Jsoup.parseBodyFragment(html, BASE_URI));
		for (Element element: clean.body().getAllElements()) {
			cleanAttributes(element);
		}
		//Don't add line breaks or indents that the text didn't have
		clean.outputSettings().prettyPrint(false);
		return clean.body().html();
	}
	
	private void cleanAttributes(Element element) {
		for (Attribute attribute: element.attributes().asList()) {
			//Filters that run later look for a url between tags or line breaks.
			//They may not find one in an attribute, that would break the tag.
			String value = attribute.getValue().replaceAll("[<>\\r\\n]", " ");
			if ("style".equals(attribute.getKey())) {
				value = cleanStyle(value);
				if (value.isEmpty()) {
					element.removeAttr("style");
					continue;
				}
			}
			element.attr(attribute.getKey(), value);
		}
	}
	
	private String cleanStyle(String style) {
		List<String> safe = new ArrayList<>();
		boolean changed = false;
		for (String declaration: style.split(";")) {
			if (isSafe(declaration)) {
				safe.add(declaration);
			} else if (!declaration.isBlank()) {
				changed = true;
			}
		}
		return changed ? String.join(";", safe).trim() : style;
	}
	
	private boolean isSafe(String declaration) {
		int colon = declaration.indexOf(':');
		if (colon<0) {
			return false;
		}
		String name = declaration.substring(0, colon).trim().toLowerCase(Locale.ROOT);
		String value = declaration.substring(colon+1);
		if (name.startsWith("margin") && NEGATIVE.matcher(value).find()) {
			//Would move the post over other parts of the page
			return false;
		}
		return (STYLES.contains(name) || STYLE_GROUPS.matcher(name).matches())
				&& !UNSAFE_STYLE_VALUE.matcher(value).find();
	}

}
