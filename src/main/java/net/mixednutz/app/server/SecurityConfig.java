package net.mixednutz.app.server;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.authentication.builders.AuthenticationManagerBuilder;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.context.DelegatingSecurityContextRepository;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.NullSecurityContextRepository;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.stereotype.Component;
import org.w3c.activitypub.security.SignedHttpHeaderAuthenticationFilter;
import org.w3c.activitypub.security.SignedHttpHeaderAuthenticationProvider;

import net.mixednutz.api.activitypub.client.ActivityPubClientManager;
import net.mixednutz.app.server.controller.web.AuthController;
import net.mixednutz.app.server.controller.web.UserEmailAddressController;
import net.mixednutz.app.server.manager.UserService;
import net.mixednutz.app.server.repository.UserProfileRepository;
import net.mixednutz.app.server.security.CsrfExpiredAccessDeniedHandler;

import static org.springframework.security.web.util.matcher.AntPathRequestMatcher.antMatcher;

/**
 * Written for Spring Security 6 (running on 5.8 until the Boot 3 upgrade):
 * lambda DSL, authorizeHttpRequests, explicit Ant matchers, explicit saving of
 * the SecurityContext and BREACH-safe (XOR-masked) CSRF tokens.
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity(prePostEnabled = false, jsr250Enabled = true)
public class SecurityConfig {

	@Autowired
	private AuthenticationConfiguration authenticationConfiguration;

	@Value("${rememberMe.key}")
	private String rememberMeKey;
	
	@Value("${rememberMe.tokenValiditySeconds}")
	private int rememberMeTokenValiditySeconds;
	
	@Autowired
	UserService userService;
	
	@Autowired(required=false)
	SslConfigurer sslConfigurer;
	
	@Autowired
	ActivityPubClientManager activityPubClientManager;
	
	@Autowired
	UserProfileRepository userProfileRepository;
	
	
	/**
	 * The AuthenticationManager built from the providers registered in
	 * {@link #configureGlobal(AuthenticationManagerBuilder)}. It is the parent of
	 * the security filter chain's own manager, is used by the signed HTTP header
	 * filter, and is injectable (e.g. UserEmailAddressController).
	 */
	@Bean
	public AuthenticationManager authenticationManager() throws Exception {
		return authenticationConfiguration.getAuthenticationManager();
	}
	
	/**
	 * Where a logged-in user's SecurityContext is kept between requests (the
	 * Spring Security 6 default). Code that logs a user in by hand must save
	 * the context here: it is no longer saved automatically.
	 */
	@Bean
	public SecurityContextRepository securityContextRepository() {
		return new DelegatingSecurityContextRepository(
				new RequestAttributeSecurityContextRepository(),
				new HttpSessionSecurityContextRepository());
	}
	
	@Bean
	public DaoAuthenticationProvider daoProvider() {
		DaoAuthenticationProvider daoProvider = new DaoAuthenticationProvider();
	    daoProvider.setUserDetailsService(userService);
	    daoProvider.setPasswordEncoder(passwordEncoder());
	    return daoProvider;
	}
	
	public SignedHttpHeaderAuthenticationProvider signedHttpHeaderProvider() {
		SignedHttpHeaderAuthenticationProvider signedHttpHeaderProvider = new SignedHttpHeaderAuthenticationProvider();
		signedHttpHeaderProvider.setActivityPubClientManager(activityPubClientManager);
		signedHttpHeaderProvider.setUserProfileRepository(userProfileRepository);
		return signedHttpHeaderProvider;
	}
		
	@Bean
	public PasswordEncoder passwordEncoder() {
		return new BCryptPasswordEncoder(14);
	}
	
	@Autowired
	public void configureGlobal(AuthenticationManagerBuilder auth)
			throws Exception {
	    auth.authenticationProvider(daoProvider());
	    auth.authenticationProvider(signedHttpHeaderProvider());
	}
	
	@Bean
	protected SignedHttpHeaderAuthenticationFilter signedHttpHeaderAuthenticationFilter() throws Exception {
		return new SignedHttpHeaderAuthenticationFilter(
				new OrRequestMatcher(antMatcher("/activitypub/**")), 
				authenticationManager());
	}
	
	/**
	 * RSS feeds are public syndication URLs: always render them as an anonymous
	 * visitor, even when the browser has a session or remember-me cookie, so a
	 * logged-in user never gets (or caches) a personalized feed. This chain is
	 * checked before {@link #filterChain(HttpSecurity)}.
	 * <p>
	 * Static resources (/css, /js, /webjars, /img) go through the main chain,
	 * which permits them, and keep the Cache-Control set in WebConfig.
	 */
	@Bean
	@Order(1)
	public SecurityFilterChain rssFilterChain(HttpSecurity http) throws Exception {
		http
			.securityMatcher(antMatcher("/rss/**"))
			.authorizeHttpRequests(authorize -> authorize
				.shouldFilterAllDispatcherTypes(true)
				.anyRequest().permitAll())
			.securityContext(context -> context.securityContextRepository(new NullSecurityContextRepository()))
			.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.requestCache(cache -> cache.disable())
			.csrf(csrf -> csrf.disable())
			.headers(headers -> headers
				.cacheControl(cacheControl -> cacheControl.disable())
				.frameOptions(frameOptions -> frameOptions.disable()));
		return http.build();
	}

	@Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
		/*
		 * Leave this chain's AuthenticationManager alone: rememberMe() adds its
		 * RememberMeAuthenticationProvider to it, and its parent is the global
		 * manager from configureGlobal() (DAO + signed HTTP header providers).
		 * Calling http.authenticationManager(...) drops the remember-me provider,
		 * and adding the DAO provider here too makes a wrong password get
		 * BCrypt-checked twice (once here, once in the parent).
		 */

    	/*
    	 * This header writer says to apply XFrame Sameorigion for everything 
    	 * EXCEPT /embed/** urls.
    	 */
//    	DelegatingRequestMatcherHeaderWriter headerWriter = new DelegatingRequestMatcherHeaderWriter(
//			new NegatedRequestMatcher(new AntPathRequestMatcher("/embed/**")),
//			new XFrameOptionsHeaderWriter(XFrameOptionsMode.SAMEORIGIN));

		/*
		 * Spring Security 6 CSRF defaults: the token is loaded only when a page
		 * uses it, and each copy written into a page is XOR-masked (BREACH).
		 * Any masked copy is accepted, so keepAlive.js can keep refreshing it.
		 */
		XorCsrfTokenRequestAttributeHandler csrfRequestHandler = new XorCsrfTokenRequestAttributeHandler();
		csrfRequestHandler.setCsrfRequestAttributeName("_csrf");

    	http
    		.headers(headers -> headers
    			.frameOptions(frameOptions -> frameOptions.disable()))
    		.csrf(csrf -> csrf
    			.csrfTokenRequestHandler(csrfRequestHandler)
    			.ignoringRequestMatchers(
    					antMatcher("/api/**"),
    					antMatcher("/activitypub/**")))
    		.exceptionHandling(exceptions -> exceptions
    			// A stale CSRF token on a form post (page left open past the session
    			// timeout) sends the user back to the page instead of a bare 403
    			.accessDeniedHandler(new CsrfExpiredAccessDeniedHandler()))
    		.securityContext(context -> context
    			.securityContextRepository(securityContextRepository())
    			.requireExplicitSave(true))
    		.sessionManagement(session -> session
    			.enableSessionUrlRewriting(false))
        	.formLogin(form -> form
	        	.loginPage("/login")
	        	.loginProcessingUrl("/j_spring_security_check")
//	        	.successHandler(new SavedRequestExceptPhotosSuccessHandler())
	        	.permitAll())
	        .rememberMe(rememberMe -> rememberMe
				.key(rememberMeKey).tokenValiditySeconds(rememberMeTokenValiditySeconds)
				.userDetailsService(userService))
	        .httpBasic(Customizer.withDefaults())
	        .logout(logout -> logout
	        	.logoutRequestMatcher(antMatcher("/logout"))
	        	.deleteCookies("JSESSIONID"))
//	        .addFilterBefore(signedHttpHeaderAuthenticationFilter(), AnonymousAuthenticationFilter.class)
//	        .addFilterAfter(lastonlineFilter, AnonymousAuthenticationFilter.class)
        	.authorizeHttpRequests(authorize -> authorize
        		.shouldFilterAllDispatcherTypes(true)
	        	.requestMatchers(
	        			antMatcher("/admin_signup"),
	        			antMatcher("/signup"),
	        			antMatcher("/about"),
	        			antMatcher("/chromecast"),
	        			antMatcher("/oauth/signup**"),
	        			antMatcher("/social-network-info"),
	        			antMatcher("/network-info"),
	        			antMatcher("/mixednutz-info"),
	        			antMatcher("/lounge"),
	        			antMatcher("/v1/lounge"),
	        			antMatcher(UserEmailAddressController.REGISTRATION_CONFIRMATION_URL)
	        			).permitAll()
	        	.requestMatchers(
	        			antMatcher("/connect/**"),
	        			antMatcher("/main/**"),
	        			antMatcher("/v1/main/**"),
	        			antMatcher("/search/**"),
	        			antMatcher("/v1/search/**"),
	        			antMatcher("/settings/**"),
	        			antMatcher("/**/loggedin/**"),
	        			antMatcher(AuthController.AUTH_THEN_REDIRECT_PREFIX),
	        			antMatcher("/**/edit"),
	        			antMatcher("/event/**"),
	        			antMatcher("/privacy/**")).authenticated()
//	        	.hasRole("MIXEDNUTZ")
	        	.anyRequest().permitAll());
    	if (sslConfigurer!=null) {
    		http.apply(sslConfigurer);
    	}
    	return http.build();
    }
	
	@Component
	@Profile("ssl")
	public class SslConfigurer extends AbstractHttpConfigurer<SslConfigurer, HttpSecurity> {

		@Override
		public void init(HttpSecurity http) throws Exception {
			http.requiresChannel(channel -> channel.anyRequest().requiresSecure());
		}

	}
	
	@Component
	public class ActivityPubConfigurer extends AbstractHttpConfigurer<ActivityPubConfigurer, HttpSecurity> {
		
		@Override
		public void init(HttpSecurity http) throws Exception {
			http.addFilterBefore(signedHttpHeaderAuthenticationFilter(), AnonymousAuthenticationFilter.class);
		}
		
	}

}
