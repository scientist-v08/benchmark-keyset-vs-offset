// Seeds a PostgreSQL table with N rows (default 1,000,000) using COPY.
//
// Setup:
//
//	go mod init seed
//	go get github.com/jackc/pgx/v5
//	go run . -dsn "postgres://postgres:postgres@localhost:5432/bench" -rows 1000000
package main

import (
	"context"
	"flag"
	"fmt"
	"log"
	"math/rand"
	"time"

	"github.com/jackc/pgx/v5"
)

const letters = "abcdefghijklmnopqrstuvwxyz0123456789"

func randString(rng *rand.Rand, n int) string {
	b := make([]byte, n)
	for i := range b {
		b[i] = letters[rng.Intn(len(letters))]
	}
	return string(b)
}

func main() {
	dsn := flag.String("dsn", "postgres://postgres:Avaali1$@localhost:5432/bench", "PostgreSQL DSN")
	rows := flag.Int("rows", 1_000_000, "number of rows to insert")
	flag.Parse()

	ctx := context.Background()
	conn, err := pgx.Connect(ctx, *dsn)
	if err != nil {
		log.Fatalf("connect: %v", err)
	}
	defer conn.Close(ctx)

	ddl := []string{
		`DROP TABLE IF EXISTS items`,
		`CREATE TABLE items (
			id           BIGSERIAL PRIMARY KEY,
			created_at   TIMESTAMP NOT NULL,
			category     INT       NOT NULL,
			title        TEXT      NOT NULL,
			payload      TEXT      NOT NULL,
			amount_cents BIGINT    NOT NULL
		)`,
	}
	for _, q := range ddl {
		if _, err := conn.Exec(ctx, q); err != nil {
			log.Fatalf("ddl: %v", err)
		}
	}

	rng := rand.New(rand.NewSource(42))
	base := time.Date(2023, 1, 1, 0, 0, 0, 0, time.UTC)
	const spanSeconds = 2 * 365 * 24 * 3600 // spread over ~2 years, so some ties exist

	start := time.Now()
	// created_at is random relative to insert order, so the index order differs
	// from heap order (realistic; avoids an unrealistically perfect clustering).
	n, err := conn.CopyFrom(
		ctx,
		pgx.Identifier{"items"},
		[]string{"created_at", "category", "title", "payload", "amount_cents"},
		pgx.CopyFromSlice(*rows, func(i int) ([]any, error) {
			return []any{
				base.Add(time.Duration(rng.Intn(spanSeconds)) * time.Second),
				rng.Intn(50),
				fmt.Sprintf("item-%d-%s", i, randString(rng, 8)),
				randString(rng, 100),
				int64(rng.Intn(1_000_000)),
			}, nil
		}),
	)
	if err != nil {
		log.Fatalf("copy: %v", err)
	}
	fmt.Printf("inserted %d rows in %s\n", n, time.Since(start))

	// Index AFTER loading (much faster), matching the ORDER BY used in the benchmark.
	start = time.Now()
	if _, err := conn.Exec(ctx, `CREATE INDEX idx_items_created_id ON items (created_at, id)`); err != nil {
		log.Fatalf("index: %v", err)
	}
	if _, err := conn.Exec(ctx, `ANALYZE items`); err != nil {
		log.Fatalf("analyze: %v", err)
	}
	fmt.Printf("index + analyze in %s\n", time.Since(start))
}