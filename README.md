# Clothes Sales

A demo e-commerce REST API written in Java with Spring Boot. It uses **PostgreSQL** as its
production database and **Redis** to store revoked JWTs. The app and both backing services run as
Docker containers via the included Compose file; tests use an in-memory H2 database in PostgreSQL
compatibility mode.

## Requirements

- Docker with Compose to run the whole stack (Spring Boot app, PostgreSQL, and Redis)
- Java 17 and Maven (or the included wrapper) only for running the app locally outside Docker

## Start the whole stack

```bash
docker compose up --build
```

This builds the Spring Boot image and starts:

- The API on `localhost:8080`
- PostgreSQL on `localhost:5432` with database `clothes_sales`, user `postgres`, and password `postgres`.
- Redis on `localhost:6379` with AOF persistence enabled.

The app waits for PostgreSQL and Redis to pass their health checks before starting. PostgreSQL and
Redis use named Docker volumes so data survives container restarts. Stop everything with
`docker compose down` (add `-v` to also remove the volumes).

## Run the application locally (optional)

If you prefer to run the app outside Docker, start only the backing services and run the app with
Maven:

```bash
docker compose up -d db redis
./mvnw spring-boot:run     # Windows: mvnw.cmd spring-boot:run
```

Hibernate creates or updates the schema on startup (`spring.jpa.hibernate.ddl-auto=update`).

Configuration can be overridden with environment variables. When running under Compose,
`POSTGRES_URL` and `REDIS_HOST` are set to the Compose service names (`db` and `redis`):

| Variable | Default | Description |
| --- | --- | --- |
| `POSTGRES_URL` | `jdbc:postgresql://localhost:5432/clothes_sales` | JDBC connection URL |
| `POSTGRES_USER` | `postgres` | Database user |
| `POSTGRES_PASSWORD` | `postgres` | Database password |
| `REDIS_HOST` | `localhost` | Redis host |
| `REDIS_PORT` | `6379` | Redis port |
| `REDIS_PASSWORD` | empty | Redis password, if your server requires one |
| `APP_JWT_SECRET` | development value in `application.properties` | JWT signing secret; set a long random value in real deployments |

## Redis usage

`POST /api/auth/logout` adds the supplied bearer token to a Redis denylist, with a TTL matching
the token's remaining validity. `JwtFilter` checks that denylist on every authenticated request,
so a logged-out token is rejected until it expires. Only a SHA-256 hash of the token is stored
in Redis. If Redis is unreachable, authentication fails open (revocation checks are skipped) and
a warning is logged.

## Run the tests

```bash
./mvnw test
```

No external services are needed: `src/test/resources/application.properties` configures an
in-memory H2 database, and the tests do not call Redis.

The integration suite (`ApiIntegrationTest`) exercises registration/login, protected endpoints,
brand/category CRUD, product CRUD, and `/api/products/search` filtering by query, category, and
brand. It asserts both status codes and response bodies.

To run the same tests in a container, use the dedicated Compose test target:

```bash
docker compose --profile test run --rm --build tests
```

The `tests` service builds the `test` stage from the `Dockerfile` and runs `mvn test` against the
in-memory H2 database, so PostgreSQL and Redis do not need to be running.

## Migrate data from the legacy SQLite file

`e-commerce.db` is the old SQLite database kept for migration purposes. To export its data
as PostgreSQL-compatible SQL:

```bash
python scripts/migrate_sqlite_to_postgres.py --output migration.sql
psql "postgresql://postgres:postgres@localhost:5432/clothes_sales" -f migration.sql
```

Start the application once before loading the SQL so Hibernate has created the tables.
Run the script against an empty database (it inserts explicit ids). Only columns that are
part of the current JPA model are exported; the legacy `product_images` table and
`products.discount_price` column are not mapped and are skipped.
