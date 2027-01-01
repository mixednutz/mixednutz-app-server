package net.mixednutz.app.server.templates;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.access.expression.DefaultWebSecurityExpressionHandler;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.context.support.GenericWebApplicationContext;
import org.springframework.web.servlet.View;
import org.thymeleaf.extras.springsecurity6.dialect.SpringSecurityDialect;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.spring6.view.ThymeleafViewResolver;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import net.mixednutz.app.server.entity.InternalTimelineElement;
import net.mixednutz.app.server.entity.User;
import net.mixednutz.app.server.entity.UserProfile;
import net.mixednutz.app.server.entity.post.journal.Journal;
import net.mixednutz.app.server.entity.post.journal.JournalComment;
import net.mixednutz.app.server.format.SafeHtmlFilter;
import net.mixednutz.app.server.format.SimpleHtmlCleaner;

/**
 * Renders shared template fragments the way a visitor sees them who isn't 
 * logged in, without starting the application.
 */
public class FragmentTemplatesTest {
	
	private static final String ATTACK = "<b>nice</b><img src=x onerror=alert(1)><script>alert(2)</script>";
	
	private final ResourceBundleMessageSource messageSource = new ResourceBundleMessageSource();
	private MockServletContext servletContext;
	private SpringTemplateEngine templateEngine;
	private GenericWebApplicationContext applicationContext;
	
	@BeforeEach
	public void setup() {
		messageSource.setBasename("messages");
		
		servletContext = new MockServletContext();
		applicationContext = new GenericWebApplicationContext(servletContext);
		applicationContext.registerBean("messageSource", ResourceBundleMessageSource.class, () -> messageSource);
		applicationContext.registerBean("simpleHtmlCleaner", SimpleHtmlCleaner.class);
		applicationContext.registerBean("safeHtmlFilter", SafeHtmlFilter.class);
		applicationContext.registerBean(DefaultWebSecurityExpressionHandler.class);
		applicationContext.refresh();
		servletContext.setAttribute(WebApplicationContext.ROOT_WEB_APPLICATION_CONTEXT_ATTRIBUTE, applicationContext);
		
		ClassLoaderTemplateResolver templateResolver = new ClassLoaderTemplateResolver();
		templateResolver.setPrefix("templates/");
		templateResolver.setSuffix(".html");
		templateEngine = new SpringTemplateEngine();
		templateEngine.setTemplateResolver(templateResolver);
		templateEngine.setTemplateEngineMessageSource(messageSource);
		templateEngine.addDialect(new SpringSecurityDialect());
		
		SecurityContextHolder.getContext().setAuthentication(new AnonymousAuthenticationToken(
				"key", "anonymousUser", AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS")));
	}
	
	@AfterEach
	public void cleanup() {
		SecurityContextHolder.clearContext();
		applicationContext.close();
	}
	
	@Test
	public void commentAndReplyAreCleaned() throws Exception {
		User author = new User();
		author.setUserId(1L);
		author.setUsername("reader");
		Journal journal = new Journal();
		JournalComment comment = comment(10L, author, journal);
		JournalComment reply = comment(11L, author, journal);
		reply.setInReplyTo(comment);
		comment.setReplies(List.of(reply));
		journal.setComments(List.of(comment, reply));
		
		String html = renderComments(journal, author);
		
		assertEquals(2, count(html, "<b>nice</b>"), html);
		assertFalse(html.contains("<img src=\"x\"") || html.contains("<img src=x"), html);
		assertFalse(html.contains("<script>alert(2)"), html);
	}
	
	@Test
	public void bodyInTheJournalEditorIsCleaned() throws Exception {
		Journal journal = new Journal();
		journal.setBody(ATTACK);
		
		String html = render("journal/fragments_journal :: editJournalForm_JS", Map.of("journal", journal));
		
		assertTrue(html.contains("nice"), html);
		assertFalse(html.contains("alert("), html);
	}
	
	@Test
	public void bioOfTheAuthorIsCleaned() throws Exception {
		UserProfile profile = new UserProfile();
		profile.setBio(ATTACK);
		User author = new User();
		author.setUserId(1L);
		author.setUsername("writer");
		Map<String, Object> model = new HashMap<>();
		model.put("profile", profile);
		model.put("author", author);
		
		String html = render("profile/fragments_profile :: authorBio(profile=${profile}, author=${author})", model);
		
		assertTrue(html.contains("<b>nice</b></span>"), html);
		assertFalse(html.contains("alert("), html);
	}
	
	@Test
	public void backToTopIsBelowTheComments() throws Exception {
		User author = new User();
		author.setUserId(1L);
		author.setUsername("reader");
		Journal journal = new Journal();
		journal.setComments(List.of(comment(10L, author, journal)));
		
		String html = renderComments(journal, author);
		
		assertEquals(1, count(html, "href=\"#top\""), html);
		assertTrue(html.indexOf("href=\"#top\"") > html.indexOf("<b>nice</b>"), html);
	}
	
	@Test
	public void noBackToTopWithoutComments() throws Exception {
		Journal journal = new Journal();
		assertEquals(0, count(renderComments(journal, null), "href=\"#top\""));
		
		journal.setComments(List.of());
		assertEquals(0, count(renderComments(journal, null), "href=\"#top\""));
	}
	
	@Test
	public void backToTopAtTheCommentForm() throws Exception {
		Map<String, Object> model = new HashMap<>();
		model.put("post", new Journal());
		
		String html = render("common/fragments_comments :: post_comment_form(post=${post}, heading='Leave a Review')", model);
		
		assertEquals(1, count(html, "href=\"#top\""), html);
		assertTrue(html.contains("Leave a Review</h4>"), html);
	}
	
	@Test
	public void copyrightEndsInTheYearOfTheBuild() throws Exception {
		//The real message file, with the build date that Maven filled in
		int buildYear = ZonedDateTime.parse(
				messageSource.getMessage("build.date", null, Locale.ENGLISH).trim()).getYear();
		
		assertCopyright("2021-"+buildYear);
	}
	
	@Test
	public void copyrightYears() throws Exception {
		useFooterMessages("2030-01-01T00:10:00Z", "2021");
		assertCopyright("2021-2030");
	}
	
	@Test
	public void copyrightOfOneYear() throws Exception {
		useFooterMessages("2027-06-01T12:00:00Z", "2027");
		assertCopyright("2027");
	}
	
	@Test
	public void copyrightWithoutStartYear() throws Exception {
		useFooterMessages("2027-06-01T12:00:00Z", null);
		assertCopyright("2027");
	}
	
	@Test
	public void noTagBoxWithoutJournals() throws Exception {
		assertEquals("", render("journal/view :: tag_posts", new HashMap<>()).trim());
		assertEquals("", render("journal/view :: tag_posts", Map.of("tagPosts", Map.of())).trim());
	}
	
	@Test
	public void tagBoxListsTheJournals() throws Exception {
		InternalTimelineElement journal = new InternalTimelineElement();
		journal.setTitle("A movie");
		journal.setUri("/writer/journal/1");
		journal.setPostedOnDate(ZonedDateTime.now());
		
		String html = render("journal/view :: tag_posts", 
				Map.of("tagPosts", Map.of("movies", List.of(journal))));
		
		assertTrue(html.contains("<h5>movies</h5>"), html);
		assertTrue(html.contains("<a href=\"/writer/journal/1\">A movie</a>"), html);
	}
	
	@Test
	public void postBoxOnlyHasButtonsThatWork() throws Exception {
		String html = render("common/fragments_timeline_templates :: home_timeline_input", new HashMap<>());
		
		assertFalse(html.contains("#newMsgModal"), html);
		assertEquals(2, count(html, "data-target=\"#newJournalModal\""), html);
	}
	
	private void assertCopyright(String years) throws Exception {
		String text = render("footer :: footer", new HashMap<>())
				.replaceAll("<[^>]*>", "").replaceAll("\\s+", " ").trim();
		String name = messageSource.getMessage("site.copyright.name", null, Locale.ENGLISH);
		
		assertTrue(text.startsWith("&copy; "+years+" "+name+".") 
				|| text.startsWith("\u00a9 "+years+" "+name+"."), text);
	}
	
	private void useFooterMessages(String buildDate, String startYear) {
		Properties messages = new Properties();
		messages.setProperty("build.date", buildDate);
		messages.setProperty("version", "1");
		messages.setProperty("site.title", "Site");
		messages.setProperty("site.copyright.name", "Owner");
		messages.setProperty("site.copyright.text", "Text");
		if (startYear!=null) {
			messages.setProperty("site.copyright.startYear", startYear);
		}
		messageSource.setBasenames();
		messageSource.setCommonMessages(messages);
	}
	
	private JournalComment comment(Long id, User author, Journal journal) {
		JournalComment comment = new JournalComment();
		comment.setCommentId(id);
		comment.setAuthor(author);
		comment.setJournal(journal);
		comment.setBody(ATTACK);
		comment.setDateCreated(ZonedDateTime.now());
		return comment;
	}
	
	private String renderComments(Journal journal, User author) throws Exception {
		Map<String, Object> model = new HashMap<>();
		model.put("post", journal);
		model.put("authors", author!=null ? Map.of(author.getUserId(), author) : Map.of());
		return render("common/fragments_comments :: post_comments(post=${post})", model);
	}
	
	private String render(String template, Map<String, Object> model) throws Exception {
		ThymeleafViewResolver viewResolver = new ThymeleafViewResolver();
		viewResolver.setTemplateEngine(templateEngine);
		viewResolver.setApplicationContext(applicationContext);
		View view = viewResolver.resolveViewName(template, Locale.ENGLISH);
		MockHttpServletResponse response = new MockHttpServletResponse();
		view.render(model, new MockHttpServletRequest(servletContext), response);
		return response.getContentAsString();
	}
	
	private int count(String text, String part) {
		return text.split(Pattern.quote(part), -1).length-1;
	}

}
