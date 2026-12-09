package dev.bladejava.internal.data;

import dev.bladejava.Db;
import dev.bladejava.Paging;
import dev.bladejava.Read;
import dev.bladejava.Who;
import dev.bladejava.internal.boot.Server;
import dev.bladejava.internal.model.JsonCodec;

import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Db.after sorts outside the SQL of the program, so that Postgres stops after the rows of one page. */
class PagedPlanTest {
    @Test
    void theRowsAfterACursorAreReadAndNoOthers() throws Exception {
        var server = Server.make(
                "create table message(id bigserial primary key, room text not null, text text not null)",
                "insert into message(room, text) select 'a', 'm' || n from generate_series(1, 50000) n");
        try (var blade = server.startAndDrop(new Object() { @Read(Who.EVERYONE) long count() { return Db.one(long.class, "select count(*) from message"); } }); var connection = DriverManager.getConnection(server.jdbc())) {
            connection.createStatement().execute("analyze message"); // as autovacuum would have, after the table filled
            var sql = Paged.afterStatement("select * from message where room = ? order by id desc", false);
            try (var explain = connection.prepareStatement("explain (analyze, format json) " + sql)) {
                explain.setString(1, "a");
                explain.setString(2, "40000");
                explain.setString(3, "21");
                try (var rows = explain.executeQuery()) {
                    rows.next();
                    var plan = (Map<?, ?>) ((Map<?, ?>) ((List<?>) JsonCodec.parse(rows.getString(1))).getFirst()).get("Plan");
                    var read = new ArrayList<Long>();
                    scans(plan, read);
                    assertTrue(!read.isEmpty() && read.stream().allMatch(count -> count <= 21), "Rows read by each scan: " + read + "\n" + sql + "\n" + plan);
                }
            }
        }
    }

    private static void scans(Map<?, ?> node, List<Long> read) {
        if (node.get("Relation Name") != null) read.add(((Number) node.get("Actual Rows")).longValue() + (node.get("Rows Removed by Filter") instanceof Number removed ? removed.longValue() : 0));
        if (node.get("Plans") instanceof List<?> plans) plans.forEach(plan -> scans((Map<?, ?>) plan, read));
    }
}
