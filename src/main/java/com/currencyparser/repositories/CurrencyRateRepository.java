package com.currencyparser.repositories;

import com.currencyparser.entities.CurrencyRate;
import com.currencyparser.entities.RateSort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Repository
public class CurrencyRateRepository {
    private static final String SELECT = "select id, code, name, rate, day_change, rate_date from currency_rates";
    private static final String INSERT = "insert into currency_rates (code, name, rate, day_change, rate_date) values (?, ?, ?, ?, ?)";
    private static final String INSERT_NEW = """
            merge into currency_rates as r
            using (values (cast(? as varchar(3)), cast(? as varchar(200)), cast(? as double precision),
                           cast(? as double precision), cast(? as date))) as v(code, name, rate, day_change, rate_date)
               on r.code = v.code and r.rate_date = v.rate_date
            when not matched then
                insert (code, name, rate, day_change, rate_date)
                values (v.code, v.name, v.rate, v.day_change, v.rate_date)
            """;
    private static final RowMapper<CurrencyRate> MAP_RATE = (rs, row) ->
            new CurrencyRate(rs.getLong("id"), rs.getString("code"), rs.getString("name"),
                    rs.getDouble("rate"), rs.getDouble("day_change"), rs.getObject("rate_date", LocalDate.class));

    private final JdbcTemplate db;

    public CurrencyRateRepository(JdbcTemplate db) {
        this.db = db;
    }

    public void createIndexes() {
        db.execute("create unique index if not exists uq_currency_date_code on currency_rates(rate_date, code)");
        db.execute("create index if not exists ix_currency_code_date on currency_rates(code, rate_date)");
    }

    public boolean existsByDate(LocalDate date) {
        return Boolean.TRUE.equals(db.queryForObject(
                "select exists (select 1 from currency_rates where rate_date = ?)", Boolean.class, date));
    }

    public List<CurrencyRate> findAll() {
        return db.query(SELECT, MAP_RATE);
    }

    public List<CurrencyRate> find(String code, LocalDate date, RateSort sort, boolean desc) {
        Query query = filteredQuery(code, date, sort, desc);
        return db.query(query.sql(), MAP_RATE, query.arguments());
    }

    public int insert(CurrencyRate rate) {
        return db.update(INSERT, rate.code(), rate.name(), rate.rate(), rate.change(), rate.date());
    }

    public int insertNew(List<CurrencyRate> rates) {
        int count = 0;
        for (int[] batch : db.batchUpdate(INSERT_NEW, rates, 250, CurrencyRateRepository::bind)) {
            for (int affected : batch) {
                if (affected < 0) {
                    throw new IllegalStateException("The JDBC driver did not return an exact insert count");
                }
                count += affected;
            }
        }
        return count;
    }

    public void seed(List<CurrencyRate> rates) {
        db.batchUpdate(INSERT, rates, 500, CurrencyRateRepository::bind);
        db.execute("analyze");
    }

    public String explain(boolean baseline, String code, LocalDate date) {
        if (baseline) {
            return db.queryForObject("explain analyze " + SELECT, String.class);
        }
        Query query = filteredQuery(code, date, RateSort.DATE, false);
        return db.queryForObject("explain analyze " + query.sql(), String.class, query.arguments());
    }

    private Query filteredQuery(String code, LocalDate date, RateSort sort, boolean desc) {
        StringBuilder sql = new StringBuilder(SELECT);
        List<Object> args = new ArrayList<>(2);
        if (code != null) {
            sql.append(" where code = ?");
            args.add(code);
        }
        if (date != null) {
            sql.append(code == null ? " where" : " and").append(" rate_date = ?");
            args.add(date);
        }
        sql.append(" order by ").append(sort.column()).append(desc ? " desc" : " asc").append(", id asc");
        return new Query(sql.toString(), args.toArray());
    }

    private static void bind(PreparedStatement statement, CurrencyRate rate) throws SQLException {
        statement.setString(1, rate.code());
        statement.setString(2, rate.name());
        statement.setDouble(3, rate.rate());
        statement.setDouble(4, rate.change());
        statement.setDate(5, Date.valueOf(rate.date()));
    }

    private record Query(String sql, Object[] arguments) {
    }
}
