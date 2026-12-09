package dev.bladejava.internal.data;

import dev.bladejava.User;
import dev.bladejava.internal.model.Limit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Postgres-backed fixed-window rate limiter for {@link Limit}. */
public final class RateLimiter {
    private RateLimiter() {}

    /**
     * Counts one call, or throws {@link Limit.Reached} when one of the counts is full; then nothing is counted.
     * shortcut: two calls at the same moment can both see one place left, so a count can go a little over.
     */
    public static void take(Limit limit, String action, Optional<User> user, String ip) {
        var who = new ArrayList<String>();
        var most = new ArrayList<Integer>();
        var per = new ArrayList<String>();
        user.ifPresent(one -> add(who, most, per, "user:" + one.id(), limit.each()));
        add(who, most, per, "ip:" + ip, limit.each());
        limit.all().ifPresent(rate -> add(who, most, per, "all", rate));
        var counted = Sql.list(Integer.class, """
                with wanted as (
                    select who, most, date_trunc(per, now()) as since from unnest(?::text[], ?::int[], ?::text[]) as w(who, most, per)),
                over as (
                    select from wanted w join blade_limit l on l.action = ? and l.who = w.who and l.since = w.since where l.count >= w.most)
                insert into blade_limit(action, who, since, count)
                select ?, who, since, 1 from wanted where not exists (select from over)
                on conflict (action, who, since) do update set count = blade_limit.count + 1
                returning 1""", who, most, per, action, action);
        if (counted.isEmpty()) throw new Limit.Reached("Too many calls of " + action + " for now. Try again later.");
    }

    private static void add(List<String> who, List<Integer> most, List<String> per, String name, Limit.Rate rate) {
        who.add(name);
        most.add(rate.most());
        per.add(rate.per());
    }

    /** Old windows count for nothing. */
    public static int forgetOld() {
        return Sql.run("delete from blade_limit where since < now() - interval '2 days'");
    }
}
