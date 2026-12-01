package bench;

import com.blazebit.persistence.Criteria;
import com.blazebit.persistence.CriteriaBuilder;
import com.blazebit.persistence.CriteriaBuilderFactory;
import com.blazebit.persistence.KeysetPage;
import com.blazebit.persistence.PagedList;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;

import java.util.*;

/**
 * Compares offset vs keyset pagination at various depths on the 'items' table.
 *
 * Run:  mvn -q compile exec:java
 * Env:  DB_URL, DB_USER, DB_PASSWORD
 * Opts: -DwalkPages=500   -Dcount=true  (also time keyset + COUNT query)
 */
public class KeysetBenchmark {

    static final int PAGE_SIZE = 100;
    static final int WARMUP = 3;
    static final int ITERATIONS = 15;
    static final int[] PAGES = {1, 10, 100, 1000, 5000, 6785, 10000};
    static final int WALK_PAGES = Integer.getInteger("walkPages", 500);
    static final boolean WITH_COUNT = Boolean.getBoolean("count");

    static final String JPQL =
            "select i from Item i order by i.createdAt asc, i.id asc";

    // Deferred join: offset over an index-only scan of ids, then fetch only 100 full rows.
    static final String DEFERRED_SQL =
            "SELECT t.* FROM items t " +
            "JOIN (SELECT id FROM items ORDER BY created_at, id LIMIT :lim OFFSET :off) x ON x.id = t.id " +
            "ORDER BY t.created_at, t.id";

    interface Op { void run(EntityManager em); }

    record Result(String scenario, String page, double medianMs, double p95Ms) {}

    public static void main(String[] args) {
        Map<String, Object> props = new HashMap<>();
        props.put("jakarta.persistence.jdbc.url",
                env("DB_URL", "jdbc:postgresql://localhost:5432/bench"));
        props.put("jakarta.persistence.jdbc.user", env("DB_USER", "postgres"));
        props.put("jakarta.persistence.jdbc.password", env("DB_PASSWORD", "Avaali1$"));
        props.put("jakarta.persistence.jdbc.driver", "org.postgresql.Driver");

        EntityManagerFactory emf = Persistence.createEntityManagerFactory("bench", props);
        CriteriaBuilderFactory cbf = Criteria.getDefault().createCriteriaBuilderFactory(emf);

        List<Result> results = new ArrayList<>();

        for (int page : PAGES) {
            // Prepare the keyset of the previous page (NOT timed): in a real app the
            // client sends this back as a cursor.
            KeysetPage ks;
            Item last;
            try (EntityManager em = emf.createEntityManager()) {
                ks = keysetBefore(cbf, em, page);
                last = page <= 1 ? null : jpqlOffset(em, page - 1).get(PAGE_SIZE - 1);
            }

            results.add(time(emf, "1 JPQL offset", page, em -> jpqlOffset(em, page)));
            results.add(time(emf, "2 Blaze offset", page, em -> blazePage(cbf, em, null, page, false)));
            results.add(time(emf, "3 Deferred-join offset", page, em -> deferredOffset(em, page)));
            results.add(time(emf, "4 Blaze KEYSET", page, em -> blazePage(cbf, em, ks, page, false)));
            if (last != null) {
                results.add(time(emf, "5 Native row-value keyset", page, em -> nativeKeyset(em, last.getCreatedAt(), last.getId())));
            }
            if (WITH_COUNT) {
                results.add(time(emf, "5 Blaze keyset + count", page, em -> blazePage(cbf, em, ks, page, true)));
            }
        }

        printTable(results);
        walk(emf, cbf);

        emf.close();
    }

    // ---- queries -------------------------------------------------------------------

    static List<Item> jpqlOffset(EntityManager em, int page) {
        return em.createQuery(JPQL, Item.class)
                .setFirstResult((page - 1) * PAGE_SIZE)
                .setMaxResults(PAGE_SIZE)
                .getResultList();
    }

    @SuppressWarnings("unchecked")
    static List<Item> deferredOffset(EntityManager em, int page) {
        return em.createNativeQuery(DEFERRED_SQL, Item.class)
                .setParameter("lim", PAGE_SIZE)
                .setParameter("off", (page - 1) * PAGE_SIZE)
                .getResultList();
    }

    @SuppressWarnings("unchecked")
    static List<Item> nativeKeyset(EntityManager em, java.time.LocalDateTime ts, long id) {
        return em.createNativeQuery(
                "SELECT * FROM items " +
                "WHERE (created_at, id) > (CAST(:ts AS timestamp), CAST(:id AS bigint)) " +
                "ORDER BY created_at, id LIMIT 100", Item.class)
            .setParameter("ts", ts)
            .setParameter("id", id)
            .getResultList();
    }

    /** ks == null -> offset pagination; ks != null and adjacent page -> keyset seek. */
    static PagedList<Item> blazePage(CriteriaBuilderFactory cbf, EntityManager em,
                                     KeysetPage ks, int page, boolean count) {
        CriteriaBuilder<Item> cb = cbf.create(em, Item.class)
                .orderByAsc("createdAt")
                .orderByAsc("id"); // unique tiebreaker
        return cb.page(ks, (page - 1) * PAGE_SIZE, PAGE_SIZE)
                .withKeysetExtraction(true)
                .withCountQuery(count)
                .getResultList();
    }

    /** Returns the KeysetPage of page (page-1), so that 'page' is its direct successor. */
    static KeysetPage keysetBefore(CriteriaBuilderFactory cbf, EntityManager em, int page) {
        if (page <= 1) return null;
        return blazePage(cbf, em, null, page - 1, false).getKeysetPage();
    }

    // ---- sequential walk (the case keyset is built for) -------------------------------

    static void walk(EntityManagerFactory emf, CriteriaBuilderFactory cbf) {
        System.out.println("\nSequential walk of " + WALK_PAGES + " pages (" + PAGE_SIZE + " rows each)");

        try (EntityManager em = emf.createEntityManager()) {
            long t0 = System.nanoTime();
            for (int p = 1; p <= WALK_PAGES; p++) {
                jpqlOffset(em, p);
                em.clear();
            }
            report("JPQL offset", System.nanoTime() - t0);
        }

        try (EntityManager em = emf.createEntityManager()) {
            long t0 = System.nanoTime();
            KeysetPage ks = null;
            for (int p = 1; p <= WALK_PAGES; p++) {
                PagedList<Item> r = blazePage(cbf, em, ks, p, false);
                ks = r.getKeysetPage();
                em.clear();
            }
            report("Blaze keyset", System.nanoTime() - t0);
        }
    }

    static void report(String name, long nanos) {
        double ms = nanos / 1e6;
        System.out.printf("  %-14s total %,10.0f ms   avg %.2f ms/page%n", name, ms, ms / WALK_PAGES);
    }

    // ---- harness ---------------------------------------------------------------------

    static Result time(EntityManagerFactory emf, String scenario, int page, Op op) {
        long[] samples = new long[ITERATIONS];
        for (int i = 0; i < WARMUP + ITERATIONS; i++) {
            try (EntityManager em = emf.createEntityManager()) {
                long t0 = System.nanoTime();
                op.run(em);
                long dt = System.nanoTime() - t0;
                if (i >= WARMUP) samples[i - WARMUP] = dt;
            }
        }
        Arrays.sort(samples);
        double median = samples[ITERATIONS / 2] / 1e6;
        double p95 = samples[(int) Math.ceil(ITERATIONS * 0.95) - 1] / 1e6;
        return new Result(scenario, String.valueOf(page), median, p95);
    }

    static void printTable(List<Result> results) {
        System.out.printf("%n%-26s %-7s %12s %12s%n", "scenario", "page", "median ms", "p95 ms");
        System.out.println("-".repeat(60));
        String lastPage = "";
        for (Result r : results) {
            if (!r.page().equals(lastPage)) {
                if (!lastPage.isEmpty()) System.out.println();
                lastPage = r.page();
            }
            System.out.printf("%-26s %-7s %12.2f %12.2f%n", r.scenario(), r.page(), r.medianMs(), r.p95Ms());
        }
    }

    static String env(String k, String def) {
        String v = System.getenv(k);
        return v == null ? def : v;
    }
}
