package com.tradingjournal.platform.common.persistence;

import org.hibernate.type.descriptor.ValueBinder;
import org.hibernate.type.descriptor.ValueExtractor;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.jdbc.BasicBinder;
import org.hibernate.type.descriptor.jdbc.BasicExtractor;
import org.hibernate.type.descriptor.jdbc.BigIntJdbcType;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * Maps MySQL BIGINT UNSIGNED (0 .. 18446744073709551615) to Java {@link BigInteger}
 * while reporting JDBC type code {@link java.sql.Types#BIGINT} so Hibernate 6
 * {@code ddl-auto=validate} passes without signed 64-bit overflow.
 */
public class UnsignedBigIntJdbcType extends BigIntJdbcType {

    @Override
    public <X> ValueBinder<X> getBinder(JavaType<X> javaType) {
        return new BasicBinder<>(javaType, this) {
            @Override
            protected void doBind(PreparedStatement st, X value, int index, WrapperOptions options) throws SQLException {
                BigInteger bi = javaType.unwrap(value, BigInteger.class, options);
                st.setBigDecimal(index, new BigDecimal(bi));
            }

            @Override
            protected void doBind(CallableStatement st, X value, String name, WrapperOptions options) throws SQLException {
                BigInteger bi = javaType.unwrap(value, BigInteger.class, options);
                st.setBigDecimal(name, new BigDecimal(bi));
            }
        };
    }

    @Override
    public <X> ValueExtractor<X> getExtractor(JavaType<X> javaType) {
        return new BasicExtractor<>(javaType, this) {
            @Override
            protected X doExtract(ResultSet rs, int paramIndex, WrapperOptions options) throws SQLException {
                BigDecimal bd = rs.getBigDecimal(paramIndex);
                return bd == null ? null : javaType.wrap(bd.toBigIntegerExact(), options);
            }

            @Override
            protected X doExtract(CallableStatement statement, int index, WrapperOptions options) throws SQLException {
                BigDecimal bd = statement.getBigDecimal(index);
                return bd == null ? null : javaType.wrap(bd.toBigIntegerExact(), options);
            }

            @Override
            protected X doExtract(CallableStatement statement, String name, WrapperOptions options) throws SQLException {
                BigDecimal bd = statement.getBigDecimal(name);
                return bd == null ? null : javaType.wrap(bd.toBigIntegerExact(), options);
            }
        };
    }
}
