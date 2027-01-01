package net.mixednutz.app.server.repository.impl;

import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;

import org.springframework.beans.factory.annotation.Autowired;

import net.mixednutz.app.server.entity.post.AbstractNotification;
import net.mixednutz.app.server.repository.PostNotificationCustomRepository;

public class PostNotificationCustomRepositoryImpl implements PostNotificationCustomRepository {

	@Autowired
    private EntityManager entityManager;

	@Override
	public <N extends AbstractNotification> Iterable<N> loadNotifications(CriteriaBuilderCallback<N> callback, Class<N> entityType) {
		CriteriaBuilder criteriaBuilder = entityManager.getCriteriaBuilder();
		CriteriaQuery<N> criteriaQuery = criteriaBuilder.createQuery(entityType);
		Root<N> itemRoot = criteriaQuery.from(entityType);
		Predicate predicate = callback.withCriteriaBuilder(criteriaBuilder, itemRoot);
		criteriaQuery.where(predicate);
		return entityManager.createQuery(criteriaQuery).getResultList();
	}
		
}
