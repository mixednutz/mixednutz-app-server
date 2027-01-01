package net.mixednutz.app.server.extensions.hibernate;

import org.hibernate.dialect.HSQLDialect;
import org.hibernate.engine.jdbc.dialect.spi.DialectResolutionInfo;
import org.hibernate.type.SqlTypes;

/**
 * Creates CLOB columns as plain "clob", whatever length the entity declares.
 */
public class CustomHsqlDialect extends HSQLDialect {

	public CustomHsqlDialect(DialectResolutionInfo info) {
		super(info);
	}

	@Override
	protected String columnType(int sqlTypeCode) {
		if (sqlTypeCode == SqlTypes.CLOB) {
			return "clob";
		}
		return super.columnType(sqlTypeCode);
	}

}
