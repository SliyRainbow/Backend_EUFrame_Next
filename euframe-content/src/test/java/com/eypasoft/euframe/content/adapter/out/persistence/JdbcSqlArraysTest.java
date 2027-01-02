package com.eypasoft.euframe.content.adapter.out.persistence;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.DisposableSqlTypeValue;
import org.springframework.jdbc.core.SqlTypeValue;

import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.util.Collection;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JdbcSqlArraysTest {

    @Test
    void bigintArrayBindsLongArrayAndFreesOnCleanup() throws SQLException {
        Connection connection = mock(Connection.class);
        PreparedStatement statement = mock(PreparedStatement.class);
        Array sqlArray = mock(Array.class);
        Long[] values = {10L, 20L, 30L};

        when(statement.getConnection()).thenReturn(connection);
        when(connection.createArrayOf("bigint", values)).thenReturn(sqlArray);

        SqlTypeValue sqlTypeValue = JdbcSqlArrays.bigintArray(values);
        assertThat(sqlTypeValue).isInstanceOf(DisposableSqlTypeValue.class);

        sqlTypeValue.setTypeValue(statement, 2, SqlTypeValue.TYPE_UNKNOWN, null);

        verify(connection).createArrayOf("bigint", values);
        verify(statement).setArray(2, sqlArray);
        verify(sqlArray, never()).free();

        ((DisposableSqlTypeValue) sqlTypeValue).cleanup();

        verify(sqlArray, times(1)).free();
    }

    @Test
    void bigintArrayPreservesEmptyArrayBindingAndFreesOnCleanup() throws SQLException {
        Connection connection = mock(Connection.class);
        PreparedStatement statement = mock(PreparedStatement.class);
        Array sqlArray = mock(Array.class);
        Long[] empty = new Long[0];

        when(statement.getConnection()).thenReturn(connection);
        when(connection.createArrayOf("bigint", empty)).thenReturn(sqlArray);

        DisposableSqlTypeValue sqlTypeValue = (DisposableSqlTypeValue) JdbcSqlArrays.bigintArray(empty);
        sqlTypeValue.setTypeValue(statement, 1, SqlTypeValue.TYPE_UNKNOWN, null);

        verify(connection).createArrayOf("bigint", empty);
        verify(statement).setArray(1, sqlArray);

        sqlTypeValue.cleanup();

        verify(sqlArray).free();
    }

    @Test
    void bigintArrayBindsSqlNullWhenArrayOrCollectionIsNull() throws SQLException {
        Connection connection = mock(Connection.class);
        PreparedStatement statement = mock(PreparedStatement.class);
        when(statement.getConnection()).thenReturn(connection);

        DisposableSqlTypeValue fromNullArray = (DisposableSqlTypeValue) JdbcSqlArrays.bigintArray((Long[]) null);
        fromNullArray.setTypeValue(statement, 1, SqlTypeValue.TYPE_UNKNOWN, null);
        fromNullArray.cleanup();

        DisposableSqlTypeValue fromNullCollection = (DisposableSqlTypeValue) JdbcSqlArrays.bigintArray((Collection<Long>) null);
        fromNullCollection.setTypeValue(statement, 2, SqlTypeValue.TYPE_UNKNOWN, null);
        fromNullCollection.cleanup();

        verify(statement).setNull(1, Types.ARRAY);
        verify(statement).setNull(2, Types.ARRAY);
        verify(connection, never()).createArrayOf(anyString(), any());
    }

    @Test
    void bigintArrayCollectionOverloadConvertsValuesAndEmptyCollections() throws SQLException {
        Connection connection = mock(Connection.class);
        PreparedStatement statement = mock(PreparedStatement.class);
        Array populatedArray = mock(Array.class);
        Array emptyArray = mock(Array.class);

        when(statement.getConnection()).thenReturn(connection);
        when(connection.createArrayOf(eq("bigint"), eq(new Long[]{1L, 2L}))).thenReturn(populatedArray);
        when(connection.createArrayOf(eq("bigint"), eq(new Long[0]))).thenReturn(emptyArray);

        DisposableSqlTypeValue populated = (DisposableSqlTypeValue) JdbcSqlArrays.bigintArray(List.of(1L, 2L));
        populated.setTypeValue(statement, 1, SqlTypeValue.TYPE_UNKNOWN, null);
        populated.cleanup();

        DisposableSqlTypeValue empty = (DisposableSqlTypeValue) JdbcSqlArrays.bigintArray(List.of());
        empty.setTypeValue(statement, 2, SqlTypeValue.TYPE_UNKNOWN, null);
        empty.cleanup();

        verify(statement).setArray(1, populatedArray);
        verify(populatedArray).free();
        verify(statement).setArray(2, emptyArray);
        verify(emptyArray).free();
    }

    @Test
    void bigintArraySupportsReuseAcrossStatementsAndMultipleBindingsPerStatement() throws SQLException {
        Connection connection = mock(Connection.class);
        PreparedStatement firstStatement = mock(PreparedStatement.class);
        PreparedStatement secondStatement = mock(PreparedStatement.class);
        Array firstArray = mock(Array.class);
        Array secondArray = mock(Array.class);
        Array thirdArray = mock(Array.class);
        Long[] values = {7L, 8L};

        when(firstStatement.getConnection()).thenReturn(connection);
        when(secondStatement.getConnection()).thenReturn(connection);
        when(connection.createArrayOf("bigint", values)).thenReturn(firstArray, secondArray, thirdArray);

        DisposableSqlTypeValue sqlTypeValue = (DisposableSqlTypeValue) JdbcSqlArrays.bigintArray(values);

        // Two parameter bindings in the same statement before cleanup
        sqlTypeValue.setTypeValue(firstStatement, 1, SqlTypeValue.TYPE_UNKNOWN, null);
        sqlTypeValue.setTypeValue(firstStatement, 2, SqlTypeValue.TYPE_UNKNOWN, null);
        sqlTypeValue.cleanup();

        verify(firstStatement).setArray(1, firstArray);
        verify(firstStatement).setArray(2, secondArray);
        verify(firstArray, times(1)).free();
        verify(secondArray, times(1)).free();

        // Reused in a subsequent statement (as in shared MapSqlParameterSource)
        sqlTypeValue.setTypeValue(secondStatement, 1, SqlTypeValue.TYPE_UNKNOWN, null);
        sqlTypeValue.cleanup();

        verify(secondStatement).setArray(1, thirdArray);
        verify(firstArray, times(1)).free();
        verify(secondArray, times(1)).free();
        verify(thirdArray, times(1)).free();
    }

    @Test
    void cleanupFreesAllArraysEvenIfOneFreeThrowsSqlException() throws SQLException {
        Connection connection = mock(Connection.class);
        PreparedStatement statement = mock(PreparedStatement.class);
        Array failingArray = mock(Array.class);
        Array healthyArray = mock(Array.class);
        Long[] values = {99L};

        when(statement.getConnection()).thenReturn(connection);
        when(connection.createArrayOf("bigint", values)).thenReturn(failingArray, healthyArray);
        doThrow(new SQLException("free failed")).when(failingArray).free();

        DisposableSqlTypeValue sqlTypeValue = (DisposableSqlTypeValue) JdbcSqlArrays.bigintArray(values);
        sqlTypeValue.setTypeValue(statement, 1, SqlTypeValue.TYPE_UNKNOWN, null);
        sqlTypeValue.setTypeValue(statement, 2, SqlTypeValue.TYPE_UNKNOWN, null);

        sqlTypeValue.cleanup();

        verify(failingArray).free();
        verify(healthyArray).free();

        // Second cleanup is a no-op because the list was cleared
        sqlTypeValue.cleanup();
        verify(failingArray, times(1)).free();
        verify(healthyArray, times(1)).free();
    }
}
