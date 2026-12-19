package net.mixednutz.app.server;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

/**
 * Spring Boot's own static mappings are off (web.resources.addMappings), so
 * files at the site root are served only if WebConfig maps them.
 */
@SpringJUnitWebConfig(WebConfigTest.Config.class)
public class WebConfigTest {

	@Configuration
	@EnableWebMvc
	@Import(WebConfig.class)
	static class Config {
	}

	@Autowired
	private WebApplicationContext context;

	private MockMvc mockMvc;

	@BeforeEach
	public void setUp() {
		mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
	}

	@Test
	public void servesRobotsTxt() throws Exception {
		mockMvc.perform(get("/robots.txt"))
			.andExpect(status().isOk())
			.andExpect(header().string("Content-Type", startsWith("text/plain")))
			.andExpect(content().string(containsString("User-agent: archive.org_bot")))
			.andExpect(content().string(containsString("User-agent: GPTBot")));
	}

}
