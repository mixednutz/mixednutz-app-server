package net.mixednutz.app.server.manager.impl;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.social.connect.ConnectionFactoryLocator;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import net.mixednutz.app.server.entity.ExternalCredentials.ExternalAccountCredentials;
import net.mixednutz.app.server.entity.ExternalCredentials.Oauth2Credentials;
import net.mixednutz.app.server.manager.ExternalAccountCredentialsManager;
import net.mixednutz.app.server.repository.ExternalCredentialsRepository;


@Service
@Transactional
public class ExternalAccountCredentialsManagerImpl extends AbstractCredentialsManager<ExternalAccountCredentials>
	implements ExternalAccountCredentialsManager {

	@PersistenceContext
	private EntityManager em;

	private TransactionTemplate requiresNew;

	private final Map<Long, Object> refreshLocks = new ConcurrentHashMap<>();

	/**
	 * Refreshes expired OAuth2 tokens and saves them in a transaction of their
	 * own, outside the caller's. Providers like Bluesky rotate the refresh token
	 * on every refresh, so the new tokens must be saved even if the caller's
	 * transaction (a feed poll, say) rolls back afterwards.
	 * <p>
	 * One refresh per credentials at a time: the stored tokens are re-read after
	 * taking the lock, so a second caller sees the first one's new tokens instead
	 * of refreshing again with a refresh token that has already been used.
	 */
	@SuppressWarnings("unchecked")
	@Override
	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	public <C extends ExternalAccountCredentials> C refresh(C creds) {
		if (!(creds instanceof Oauth2Credentials) || creds.getId() == null) {
			// Nothing to refresh (OAuth1 tokens don't expire)
			return (C) super.refresh(creds);
		}
		Object lock = refreshLocks.computeIfAbsent(creds.getId(), id -> new Object());
		synchronized (lock) {
			return (C) requiresNew.execute(status -> {
				Oauth2Credentials current = em.find(Oauth2Credentials.class, creds.getId());
				return ExternalAccountCredentialsManagerImpl.super.refresh(current != null ? current : creds);
			});
		}
	}

	@Autowired
	public void setDao(ExternalCredentialsRepository repository) {
		super.setAbstractCredentialsRepository(repository);
	}

	@Autowired
	public void setConnectionFactoryLocator(
			ConnectionFactoryLocator connectionFactoryLocator) {
		super.setConnectionFactoryLocator(connectionFactoryLocator);
	}

	@Autowired
	public void setTransactionManager(PlatformTransactionManager transactionManager) {
		this.requiresNew = new TransactionTemplate(transactionManager);
		this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
	}

}
