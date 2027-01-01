package net.mixednutz.app.server.manager.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import net.mixednutz.api.core.model.NetworkInfo;
import net.mixednutz.api.model.IUser;
import net.mixednutz.app.server.entity.InternalTimelineElement;
import net.mixednutz.app.server.entity.User;
import net.mixednutz.app.server.entity.UserProfile;
import net.mixednutz.app.server.entity.post.journal.Journal;
import net.mixednutz.app.server.entity.post.journal.JournalComment;
import net.mixednutz.app.server.format.SafeHtmlFilter;
import net.mixednutz.app.server.format.SimpleHtmlCleaner;
import net.mixednutz.app.server.manager.ApiElementConverter;
import net.mixednutz.app.server.manager.post.journal.impl.JournalCommentEntityConverter;

public class ApiManagerImplTest {
	
	private static final String BASE_URL = "https://example.com";
	private static final String ATTACK = "<b>nice</b><img src=x onerror=alert(1)>";
	
	private ApiManagerImpl manager;
	private User author;
	private Journal journal;
	
	@BeforeEach
	public void setup() {
		NetworkInfo networkInfo = new NetworkInfo();
		networkInfo.setHostName("example.com");
		networkInfo.setId("example_com");
		JournalCommentEntityConverter converter = new JournalCommentEntityConverter();
		ReflectionTestUtils.setField(converter, "networkInfo", networkInfo);
		
		manager = new ApiManagerImpl();
		ReflectionTestUtils.setField(manager, "apiElementConverters", List.<ApiElementConverter<?>>of(converter));
		ReflectionTestUtils.setField(manager, "simpleHtmlCleaner", new SimpleHtmlCleaner());
		ReflectionTestUtils.setField(manager, "safeHtmlFilter", new SafeHtmlFilter());
		
		author = new User();
		author.setUserId(1L);
		author.setUsername("reader");
		journal = new Journal();
		journal.setId(5L);
		journal.setSubject("Subject");
		journal.setAuthor(author);
	}
	
	@Test
	public void commentInTheFeedIsCleaned() {
		JournalComment comment = new JournalComment();
		comment.setCommentId(10L);
		comment.setAuthor(author);
		comment.setJournal(journal);
		comment.setBody(ATTACK);
		
		InternalTimelineElement element = manager.toTimelineElement(comment, null, BASE_URL);
		
		assertEquals("<b>nice</b>", element.getDescription());
		assertEquals("Subject", element.getInReplyToTitle());
	}
	
	@Test
	public void profileIsCleaned() {
		UserProfile profile = new UserProfile();
		profile.setBio(ATTACK);
		profile.setPronouns("<b>they</b>/them<img src=x onerror=alert(1)>");
		
		IUser user = manager.toUser(author, profile, BASE_URL);
		
		UserProfile result = (UserProfile) user.getProfileData();
		assertEquals("<b>nice</b>", result.getBio());
		assertEquals("they/them", result.getPronouns());
	}
	
	@Test
	public void descriptionOfAPostKeepsHtmlButNoScripts() {
		journal.setDescription("<img src=\"/cover.png\" onerror=\"alert(1)\"><h2>Tom</h2><script>alert(2)</script>");
		
		InternalTimelineElement element = manager.toTimelineElement(journal, null, BASE_URL);
		
		assertEquals("<img src=\"/cover.png\"><h2>Tom</h2>", element.getDescription());
	}
	
	@Test
	public void postWithoutDescription() {
		assertNull(manager.toTimelineElement(journal, null, BASE_URL).getDescription());
	}

}
