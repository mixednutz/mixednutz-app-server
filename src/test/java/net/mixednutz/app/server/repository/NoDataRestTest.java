package net.mixednutz.app.server.repository;

import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;
import org.springframework.util.ClassUtils;

/**
 * Repositories are only used through the service layer. With Spring Data REST 
 * on the classpath, Spring Boot would also give each one its own web address.
 */
public class NoDataRestTest {
	
	@Test
	public void springDataRestIsNotOnTheClasspath() {
		assertFalse(ClassUtils.isPresent(
				"org.springframework.data.rest.webmvc.RepositoryRestController", null));
	}

}
