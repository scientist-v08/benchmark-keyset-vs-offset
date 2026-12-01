# Keyset vs Offset Pagination Benchmark

A benchmark comparing the latency of different database pagination strategies using Blaze-Persistence, and native PostgreSQL queries.

The objective is to understand how pagination performance changes as the requested page gets deeper, and to determine which strategy is best suited for different application requirements.

## Pagination Strategies

This benchmark compares the following approaches:

| Strategy | Description |
|---|---|
| JPQL Offset | Traditional offset pagination using JPQL and `Pageable` |
| Blaze Offset | Offset pagination using Blaze-Persistence |
| Deferred-Join Offset | Offset pagination that first retrieves matching IDs and then fetches the complete entities |
| Blaze Keyset | Cursor-based pagination using Blaze-Persistence |
| Native Row-Value Keyset | Native PostgreSQL keyset pagination using row-value comparisons |

## Benchmark Results

The following results were obtained from the benchmark.

All values are in milliseconds.

### Page 1

| Strategy | Median | P95 |
|---|---:|---:|
| JPQL Offset | 8.29 | 18.50 |
| Blaze Offset | 5.99 | 7.89 |
| Deferred-Join Offset | 5.12 | 7.20 |
| Blaze Keyset | 4.59 | 6.43 |

### Page 10

| Strategy | Median | P95 |
|---|---:|---:|
| JPQL Offset | 4.44 | 5.58 |
| Blaze Offset | 5.65 | 6.73 |
| Deferred-Join Offset | 4.12 | 5.32 |
| Blaze Keyset | 6.32 | 7.24 |
| Native Row-Value Keyset | 3.93 | 4.48 |

### Page 100

| Strategy | Median | P95 |
|---|---:|---:|
| JPQL Offset | 10.01 | 11.33 |
| Blaze Offset | 11.47 | 13.23 |
| Deferred-Join Offset | 3.90 | 4.73 |
| Blaze Keyset | 5.18 | 7.46 |
| Native Row-Value Keyset | 3.14 | 3.46 |

### Page 1,000

| Strategy | Median | P95 |
|---|---:|---:|
| JPQL Offset | 162.32 | 193.79 |
| Blaze Offset | 159.88 | 179.85 |
| Deferred-Join Offset | 11.54 | 12.43 |
| Blaze Keyset | 4.07 | 8.41 |
| Native Row-Value Keyset | 2.46 | 2.82 |

### Page 5,000

| Strategy | Median | P95 |
|---|---:|---:|
| JPQL Offset | 639.00 | 691.79 |
| Blaze Offset | 636.91 | 673.92 |
| Deferred-Join Offset | 38.21 | 40.60 |
| Blaze Keyset | 3.33 | 4.11 |
| Native Row-Value Keyset | 2.04 | 2.31 |

### Page 6,785

| Strategy | Median | P95 |
|---|---:|---:|
| JPQL Offset | 856.23 | 912.91 |
| Blaze Offset | 857.18 | 918.89 |
| Deferred-Join Offset | 51.24 | 55.46 |
| Blaze Keyset | 3.29 | 5.15 |
| Native Row-Value Keyset | 1.91 | 2.20 |

### Page 10,000

| Strategy | Median | P95 |
|---|---:|---:|
| JPQL Offset | 1,294.95 | 1,370.21 |
| Blaze Offset | 1,271.62 | 1,351.30 |
| Deferred-Join Offset | 74.07 | 75.95 |
| Blaze Keyset | 3.55 | 5.20 |
| Native Row-Value Keyset | 2.00 | 2.17 |

## Sequential Pagination Benchmark

A separate benchmark traversed 500 consecutive pages, with 100 rows per page.

| Strategy | Total Time | Average per Page |
|---|---:|---:|
| JPQL Offset | 13,080 ms | 26.16 ms |
| Blaze Keyset | 1,496 ms | 2.99 ms |

Blaze keyset completed the sequential traversal approximately **8.7 times faster** than JPQL offset pagination.

This demonstrates the advantage of cursor-based pagination when the application continuously requests the next page rather than jumping to arbitrary page numbers.

## Key Observations

### 1. Traditional offset pagination becomes expensive at deeper pages

JPQL offset and Blaze offset show similar performance characteristics.

At page 10,000:

- JPQL Offset: 1,294.95 ms median
- Blaze Offset: 1,271.62 ms median

The database must scan or traverse the preceding rows before returning the requested page. As the offset increases, the amount of work required by the database also increases.

For deep pagination, traditional offset pagination can therefore become prohibitively expensive.

### 2. Deferred-join offset significantly improves deep-page performance

Deferred-join pagination reduces the cost of fetching complete entities by first selecting only the IDs of the requested page.

Instead of retrieving and discarding a large number of complete rows, the database performs the offset operation on a narrow index-oriented query and then fetches the corresponding entities.

At page 10,000:

- JPQL Offset: 1,294.95 ms
- Deferred-Join Offset: 74.07 ms

This is approximately **17.5 times faster** than traditional JPQL offset pagination in this benchmark.

Deferred-join offset is particularly useful when users need to jump directly to an arbitrary page without having a previously established cursor.

### 3. Keyset pagination maintains low latency at deeper pages

Keyset pagination does not need to skip all preceding rows.

Instead, it uses the values from the last row of the previous page as a cursor and retrieves the next set of rows after that position.

At page 10,000:

- Blaze Keyset: 3.55 ms median
- Native Row-Value Keyset: 2.00 ms median

The latency remains relatively stable as the requested depth increases.

This makes keyset pagination an excellent choice for sequential traversal of large datasets.

### 4. Native row-value keyset pagination performs best in this benchmark

The native PostgreSQL row-value keyset implementation consistently produced the lowest median latency among the measured strategies at the deeper pages.

At page 10,000, its median latency was approximately **2 ms**, compared with 3.55 ms for Blaze keyset.

The native implementation can take advantage of PostgreSQL's row-value comparison syntax and a matching composite index.

However, the result is specific to the query, schema, database, and benchmark environment. Native SQL should be benchmarked against Blaze-Persistence before choosing one over the other.

## Conclusions

### 1. Use keyset pagination for sequential traversal

For infinite scrolling, "Load More" buttons, Next/Previous navigation, and batch exports, keyset pagination is generally the preferred solution.

It avoids the growing cost of large offsets and provides predictable performance when traversing large datasets.

Blaze-Persistence keyset pagination is a good choice when you want an abstraction that integrates with JPA and supports cursor-based pagination.

Based on this benchmark, Blaze keyset maintained approximately 3–6 ms median latency at the tested deeper pages, while native row-value keyset achieved approximately 2 ms.

Keyset pagination also avoids the typical offset-pagination shifting problem when new rows are inserted before the current cursor. However, it does not automatically guarantee a perfectly consistent snapshot across multiple requests. A stable ordering, appropriate transaction or snapshot semantics, and a clear policy for concurrent updates are still important.

### 2. Use deferred-join offset for arbitrary deep-page access

For applications that require users to jump directly to arbitrary pages, deferred-join offset is a practical optimization.

Examples include:

- Clicking "Page 5,000" in a page-number navigation bar
- Administrative tables with arbitrary page navigation
- Search results where users need to jump to a specific page
- Applications where a cursor cannot be retained or supplied

In this benchmark, deferred-join offset reduced a deep-page query from approximately 1.3 seconds to 74 ms at page 10,000.

It is significantly faster than fetching full entities through traditional offset pagination, although it still becomes slower as the offset increases.

### 3. Benchmark keyset pagination carefully

Keyset pagination is not a direct replacement for every offset query.

Before using it, verify the following:

- The ordering columns form a deterministic, unique ordering.
- The cursor contains every column required by the ordering.
- Nullable ordering columns are handled correctly.
- The comparison operators match the sort direction.
- A suitable composite index exists.
- The database query plan actually uses the index efficiently.
- Concurrent inserts and updates are handled according to the application's consistency requirements.

For example, ordering by `created_at` alone may not be sufficient because multiple rows can have the same timestamp.

A unique tie-breaker such as `id` should be included:

```sql
ORDER BY created_at ASC, id ASC
```

The corresponding cursor condition is:

```sql
WHERE (created_at, id) > (:lastCreatedAt, :lastId)
ORDER BY created_at ASC, id ASC
LIMIT :limit
```

This row-value comparison is supported by PostgreSQL and is particularly useful for composite keyset pagination.

## Deferred-Join Offset Implementation

The following implementation uses Spring Data JPA with a native PostgreSQL query.

### Entity

```java
@Entity
@Table(name = "items")
public class Item {

    @Id
    private Long id;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    private int category;

    private String title;

    private String payload;

    @Column(name = "amount_cents")
    private long amountCents;

    public Long getId() {
        return id;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public int getCategory() {
        return category;
    }

    public String getTitle() {
        return title;
    }

    public String getPayload() {
        return payload;
    }

    public long getAmountCents() {
        return amountCents;
    }
}
```

### Repository

```java
public interface ItemRepository
        extends JpaRepository<Item, Long> {

    @Query(
        value = """
            SELECT t.*
            FROM items t
            JOIN (
                SELECT id
                FROM items
                ORDER BY created_at ASC, id ASC
                LIMIT :limit OFFSET :offset
            ) x ON x.id = t.id
            ORDER BY t.created_at ASC, t.id ASC
            """,
        countQuery = """
            SELECT count(*)
            FROM items
            """,
        nativeQuery = true
    )
    Page<Item> findPageDeferred(
            @Param("limit") int limit,
            @Param("offset") long offset,
            Pageable pageable
    );
}
```

### Service

```java
Pageable pageable = PageRequest.of(page, size);

return itemRepository.findPageDeferred(
        pageable.getPageSize(),
        pageable.getOffset(),
        pageable
);
```

The inner query retrieves only the IDs for the requested page. The outer query then fetches the complete entities using those IDs.

This reduces the amount of data that must be processed while skipping rows.

## Important: Create the Correct Database Index

The deferred-join query depends on an index that matches its ordering.

For PostgreSQL:

```sql
CREATE INDEX idx_items_created_at_id
ON items (created_at ASC, id ASC);
```

This composite index supports the ordered ID lookup and helps the database efficiently locate the requested page.

The same ordering should be used consistently in the inner query and outer query.

For keyset pagination, the index should also match the cursor's ordering columns.

## Final Recommendation

| Requirement | Recommended Strategy |
|---|---|
| Infinite scrolling | Blaze Keyset |
| Sequential "Load More" | Blaze Keyset |
| Sequential batch export | Keyset |
| Arbitrary deep-page navigation | Deferred-Join Offset |
| Maximum performance with PostgreSQL-specific SQL | Native Row-Value Keyset |
| Simple pagination for shallow pages | JPQL Offset |

**The main takeaway:** Offset pagination is convenient for arbitrary page access, but it becomes expensive at deep offsets. Deferred-join offset is a strong optimization when arbitrary page navigation is required. For sequential traversal of large datasets, keyset pagination provides substantially more stable latency and is generally the better choice.

