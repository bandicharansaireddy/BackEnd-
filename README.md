# FreshMart API

Spring Boot 3 / Java 17 API for the separate FreshMart frontend repository. The backend Git remote is `https://github.com/bandicharansaireddy/BackEnd-.git`.

## Current implementation

- Maven project with Spring Web, Security, Data JPA, Bean Validation, MySQL, Flyway, JJWT, and test dependencies
- Flyway `V1` creates categories and products and seeds a small illustrative catalog
- Public product/category read APIs with paging, search, category, price filtering, and sorting
- DTO responses, CORS origin configuration, and Hibernate schema validation
- Registration, email/mobile login, BCrypt password hashes, `/me`, short-lived issuer-checked JWT access tokens, and rotating hashed refresh sessions in HttpOnly cookies
- Forgot-password OTP creation/verification, attempt and expiry checks, password change/reset, and refresh-session revocation
- Owner-scoped persistent carts and delivery addresses, plus transactional order creation with product locks, server-calculated totals, and stock updates
- MySQL credentials and JWT signing secret are read from the environment

Admin product/category/order management and paged user listings are available under `/api/admin/**` for accounts whose database role is `ADMIN`. Public registration always creates `CUSTOMER` accounts. Promote a trusted local account manually in Workbench after confirming its email; do not expose role editing through the public API:

```sql
UPDATE users SET role = 'ADMIN' WHERE email = 'your-local-admin@example.com';
```

Sign in again (or refresh the session) to receive an access token with the updated role. Order status transitions are restricted; cancelling a placed or processing demo order restores its reserved stock. A production mail/SMS provider and full database integration testing remain future milestones. Orders are recorded as `DEMO_UNPAID`; this project does not process payment.

## Prerequisites

- Java 17 or newer (Java 27 is also suitable)
- Maven 3.9+
- MySQL Server 8.0.46

Maven was not available on PATH during initial project inspection. Install Maven, then verify with `mvn -version` before building.

## Database setup

Start the Windows service `MySQL80`, then create the local database and a least-privileged development account in MySQL Workbench or the MySQL CLI:

```sql
CREATE DATABASE freshmart CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE USER 'freshmart'@'localhost' IDENTIFIED BY 'choose-a-local-password';
GRANT ALL PRIVILEGES ON freshmart.* TO 'freshmart'@'localhost';
```

Replace the sample password with a local value and keep it out of source control. The API runs Flyway migrations on startup; Hibernate uses `ddl-auto: validate` and does not create production schema.

## Configure and run

Set local environment variables in PowerShell (values are examples; do not commit them):

```powershell
$env:DB_URL = 'jdbc:mysql://localhost:3306/freshmart?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC'
$env:DB_USERNAME = 'freshmart'
$env:DB_PASSWORD = '<your-local-database-password>'
$env:FRONTEND_ORIGIN = 'http://localhost:5173'
$keyBytes = New-Object byte[] 48
[Security.Cryptography.RandomNumberGenerator]::Fill($keyBytes)
$env:JWT_SECRET = [Convert]::ToBase64String($keyBytes)
[Array]::Clear($keyBytes, 0, $keyBytes.Length)
mvn spring-boot:run
```

Alternatively, copy `application-local.example.yml` to ignored `application-local.yml`, supply values via environment variables, and activate `local` with `SPRING_PROFILES_ACTIVE=local`. The local profile stores OTP messages in memory and exposes them once at `GET http://localhost:8080/api/dev/otp?email=buyer@example.com`; the endpoint accepts loopback requests only. OTPs expire after five minutes and are never logged. Outside the `local` profile, the no-op delivery adapter does not send mail; configure a real provider before deploying password recovery. Never place real credentials in tracked YAML.

Startup order: start MySQL, start the backend at `http://localhost:8080`, then start the frontend at `http://localhost:5173`.

## API examples

```http
GET http://localhost:8080/api/public/products?q=mango&category=fruit&page=0&size=12&sort=price-asc
GET http://localhost:8080/api/public/products/1
GET http://localhost:8080/api/public/categories
GET http://localhost:8080/api/public/categories/1/products?page=0&size=12
POST http://localhost:8080/api/auth/register
POST http://localhost:8080/api/auth/login
POST http://localhost:8080/api/auth/refresh
POST http://localhost:8080/api/auth/logout
GET http://localhost:8080/api/auth/me  (Authorization: Bearer <short-lived access token>)
POST http://localhost:8080/api/auth/forgot-password
POST http://localhost:8080/api/auth/verify-otp
POST http://localhost:8080/api/auth/reset-password
PUT  http://localhost:8080/api/auth/change-password  (Authorization: Bearer <short-lived access token>)
GET  http://localhost:8080/api/cart                 (Authorization: Bearer <short-lived access token>)
POST http://localhost:8080/api/cart/items           (Authorization: Bearer <short-lived access token>)
PUT  http://localhost:8080/api/cart/items/{id}      (Authorization: Bearer <short-lived access token>)
DELETE http://localhost:8080/api/cart/items/{id}    (Authorization: Bearer <short-lived access token>)
GET  http://localhost:8080/api/addresses            (Authorization: Bearer <short-lived access token>)
POST http://localhost:8080/api/addresses            (Authorization: Bearer <short-lived access token>)
POST http://localhost:8080/api/orders               (Authorization: Bearer <short-lived access token>)
GET  http://localhost:8080/api/orders               (Authorization: Bearer <short-lived access token>)
GET  http://localhost:8080/api/orders/{id}          (Authorization: Bearer <short-lived access token>)
GET  http://localhost:8080/api/admin/dashboard      (ADMIN role required)
POST http://localhost:8080/api/admin/products       (ADMIN role required)
PUT  http://localhost:8080/api/admin/products/{id}  (ADMIN role required)
DELETE http://localhost:8080/api/admin/products/{id} (soft deactivation; ADMIN required)
POST http://localhost:8080/api/admin/categories     (ADMIN role required)
GET  http://localhost:8080/api/admin/orders         (ADMIN role required)
PATCH http://localhost:8080/api/admin/orders/{id}/status (ADMIN role required)
GET  http://localhost:8080/api/admin/users          (ADMIN role required)
```

Cart item request: `{"productId":1,"quantity":2}`. Address request: `{"fullName":"Fresh Buyer","mobile":"9876543210","addressLine":"12 Market Road, Jubilee Hills","city":"Hyderabad","pincode":"500033"}`. Place an order with `{"addressId":1}`; the API reads the authenticated user's cart, checks stock under product row locks, computes subtotal and delivery fee, decrements inventory, clears the cart, and returns an order marked `DEMO_UNPAID`. Clients must not submit prices or totals.

See `docs/freshmart-api.postman_collection.json` for an importable Postman collection. Product and order lists use a stable `content`, `number`, `size`, and totals page envelope.

## Security status

Refresh cookies are HttpOnly, SameSite=Strict, scoped to `/api/auth`, and use the configurable Secure flag (`JWT_REFRESH_SECURE=true` for HTTPS deployments). Refresh and logout require the exact configured frontend `Origin`. Access tokens are returned in JSON and should remain in frontend memory; the refresh token is never returned to JavaScript. Logout revokes the supplied refresh session; password changes/resets revoke all refresh sessions; access JWTs expire after a short configured lifetime. Reset codes are BCrypt-hashed in MySQL, expire after five minutes, allow five verification attempts, and can be requested once per account per minute. Forgot-password requests are limited to ten per source IP per fifteen-minute window using an HMAC of the address (no raw IP is stored); put the API behind a trusted proxy and configure its network limits as well. The reset challenge is a one-use, five-minute JWT bound to the verified OTP row. Public catalog/auth entry points are open; other routes require a valid signed access JWT. Admin roles and broader ownership tests remain unfinished. No payment-card data is collected.

## Build and tests

```powershell
mvn test
mvn package
```

These commands require Maven and a reachable dependency repository. Integration tests will also need the configured MySQL database or a dedicated test database.

## Username and cookie authentication

Flyway V5 adds usernames and revocable access-token records. Existing accounts receive reserved legacy usernames and can still sign in with email or mobile. The browser uses the username contract. Legacy clients can continue to send identifier to receive a short-lived Bearer token.

| Method and path | Request and response |
|---|---|
| POST /api/users/register | Send username, email and a password of at least six characters with uppercase, lowercase, a digit and a special character. Optional fullName and mobile are supported. Returns 201 with username and CUSTOMER. |
| POST /api/auth/login | Send username and password for cookie mode. Returns username, role and expiry and sets authToken and freshmart_refresh. |
| GET /api/users/me | Returns username and role from the authenticated session. |
| POST /api/auth/refresh?cookieOnly=true | Rotates the refresh session and updates the HttpOnly cookies without returning a Bearer token. |
| POST /api/auth/logout | Revokes the active session and clears both cookies. |

Set FRONTEND_ORIGIN to the exact Vite origin for credentialed requests. Set JWT_REFRESH_SECURE=true with HTTPS. Cookie-authenticated writes require the configured Origin header. The API also supports /admin as a role-gated alias for /api/admin.

## Catalog routes

The production customer endpoints are GET /api/categories and GET /api/products. Both require an active session. The protected products response preserves the existing pagination fields and adds the current username. Use categoryName for an exact category-name match or category for legacy slugs. Individual product cards include the legacy imageUrl and an ordered imageUrls array.

Guests use the equivalent GET /api/public/categories and GET /api/public/products routes, including /api/public/products/{id} and /api/public/categories/{id}/products. Public DTOs do not expose user details. V6 preserves existing product IDs and prices and backfills position-zero product image rows.

## Phase 3 cart

Signed-in cart routes are GET /api/cart, GET /api/cart/count, POST /api/cart/add, PUT /api/cart/update and DELETE /api/cart/remove. Mutations use JSON productId, with quantity also required for update. A cookie-authenticated write needs the configured Origin. The response holds cart items and summary with subtotalInr, shippingInr, totalProducts and totalInr. Shipping is INR 40 below INR 499 for nonempty baskets and free at or above INR 499. Empty carts have zero shipping. GET /api/cart/count returns the total unit count. The legacy item-ID routes remain supported. V7 keeps all old cart relationships and adds guest import receipts. The checkout still places unpaid demo orders.

## Razorpay Test Mode

See the FreshMart workspace docs/PAYMENT_TEST_MODE.md for isolated MySQL, process-scoped PowerShell configuration, official test details and manual Razorpay verification. Install the SDK through Maven. The application starts without Razorpay keys and reports a safe configuration error on checkout. Only Test Mode keys are accepted.


## Windows Test Mode

Run `../Start-Backend.ps1` in PowerShell and enter credentials in its private prompts. See the [Test Mode runbook](../docs/PAYMENT_TEST_MODE.md).


## Customer paid order history

GET /api/orders?page=0&size=10 returns username, orders and pagination metadata. The legacy content field mirrors orders. Only the authenticated customer's SUCCESS and PAID orders are returned, newest first. Each item includes productId, name, description, imageUrl, unit, purchased quantity, unitPriceInr and lineTotalInr. GET /api/orders/{id} returns the same purchase DTO for an owned paid order and 404 for missing, unpaid or foreign orders. Both routes require authentication. Currency amounts are exact decimal INR values. The history response omits addresses and payment credentials.


Phase 6 isolated build passed 41 tests and validated all migrations on clean and populated schemas. See docs/PHASE_6_INTEGRATION.md at the FreshMart project root.


## 2026-11-28 — Phase 7A Admin Services audit

Admin Phase 7A documents proposed API contracts in the FreshMart root docs/ADMIN_SERVICES_REQUIREMENTS.md. Existing routes and Postman requests are unchanged pending implementation.


## Phase 7B Admin Login and bootstrap

Admin bootstrap is disabled by default. In a private process set FRESHMART_ADMIN_BOOTSTRAP_ENABLED=true with FRESHMART_ADMIN_USERNAME, FRESHMART_ADMIN_EMAIL and FRESHMART_ADMIN_PASSWORD. The password must satisfy the existing complexity policy, contain at least 12 characters and fit within 72 UTF-8 bytes. An existing ADMIN, active or inactive, prevents provisioning. Use private local entry and remove the bootstrap variables after first startup. No migration is required.

## Phase 7D admin product management checkpoint

POST /admin/products/add and POST /api/admin/products/add create an active product and return 201 with ProductResponse. The request contains categoryId, name, description, priceInr, stockQuantity and imageUrl. Unit defaults to each when omitted. Validation requires positive INR with up to two decimals, whole stock from 0 through 100000, an existing category and an HTTP(S) image URL. The legacy POST /products admin route remains available.

DELETE /admin/products/delete and DELETE /api/admin/products/delete accept a positive productId query parameter and return 204. Unknown product and category IDs return 404. Invalid input returns 400. All product administration routes require ADMIN and retain the existing Origin and session protections. Deletion locks the product row, checks current unresolved checkout snapshots and returns 409 on conflict. The alias and active=false edit route use the same guard. Soft deletion clears only matching cart items within the transaction and preserves the product, image and order records. A repeated deletion returns 204 when no unresolved checkout exists. Deleted products cannot be edited or reactivated. Stock and checkout writers use the same product lock.

The existing modal now selects a genuine catalog category, provides product identification when available, and requires explicit deletion confirmation before sending a request. The other six modal actions retain their existing behavior. No CSS or schema changes are included. Live deployment and disposable-product browser verification are pending.

Phase 7D closed on 2026-11-29. Live rendered Fruit product addition and removal, isolated payment conflict protection, two-customer cart cleanup and seven-page responsive comparison passed. Phase 7D is live and Phase 7E awaits approval. See the Admin Services test report for capture limitations and case evidence.

## Phase 7E administrator user management checkpoint

GET /admin/user/getbyid and /api/admin/user/getbyid accept a positive userId query parameter. PATCH /admin/user/modify and /api/admin/user/modify accept the immutable userId plus one or more of username, email and role. Changes to role require confirmRoleChange=true. Both endpoints return only id, username, email, role and joiningDate. Invalid input returns 400, unknown IDs return 404, and identity conflicts or demotion of the last active administrator return 409. Existing role and Origin checks apply. The update rechecks the acting session after acquiring locks.

Changed usernames use the registration character rule and Phase 7E's six-character minimum. Existing usernames are preserved on unchanged submissions. Username and email are normalized to lowercase and surrounding whitespace is rejected. Database uniqueness constraints remain the final backstop. Administrators may change their own identity, or demote themselves when another active administrator remains. Self changes require fresh sign-in.

User modifications lock active administrator rows in ID order and then the target identity row. Login locks the selected identity. Refresh and recovery coordinate with identity updates through the user row. Effective identity changes and revocation of the affected access, refresh and outstanding recovery credentials share one transaction. Unchanged submissions retain sessions. Product, cart, order, payment and snapshot ownership remains keyed by immutable IDs. No migrations or CSS changes were added.

View User Details and Modify User use the existing reusable dialog. Modify loads the current record before editing and requires explicit confirmation for role changes. The four business reporting cards remain deferred. TypeScript build and production npm audit passed. Live deployment, final visual comparison and complete case outcomes remain pending.

Phase 7E closed on 2026-11-29 with all 44 Admin Services references passed. Live user details and disposable identity edits passed. Isolated MySQL covered role protection, recovery revocation and rollback. The seven-page desktop and mobile comparison passed with capture limitations documented in the Admin Services test report. Phase 7F awaits approval.

## Phase 7F business reporting checkpoint

GET /admin/business/daily?date=YYYY-MM-DD, /monthly?month=1&year=2026, /yearly?year=2026 and /overall are ADMIN-only, with matching /api/admin/business aliases. Invalid input returns 400. The response contains period, timeZone, startInclusive, endExclusive, totalRevenueInr as an exact decimal string, and categories with id, name and quantitySold. Overall has null boundaries. Empty periods return 0.00 and an empty category list.

Revenue sums final stored orders.total_inr once per order, including original delivery. It includes SUCCESS and PAID only. The reporting period follows the approved payment_verified_at convention with inclusive start and exclusive end in Asia/Kolkata converted to UTC instants. Eligible legacy records with no verification timestamp appear in Overall only, with a dashboard undated-paid count. The category query groups SUM(order_items.quantity) through the current product category, including inactive products. Category reassignment can change historical attribution because order items lack a category snapshot.

A read-only REPEATABLE_READ transaction holds one MySQL snapshot for both parameterized aggregate queries. The dashboard shares the revenue eligibility rule and distinguishes paid counts and recorded totals from operational counts and Test Mode amounts. All four report actions reuse the shared modal, display only backend results and preserve existing styles. No migration, index or CSS changes are included. Isolated build and live verification evidence is recorded separately.

Phase 7F closed on 2026-11-29. All 56 Admin Services references passed. The live four report periods and dashboard matched independent read-only SQL at INR 416.00 in Test Mode totals, with Fruit 1 and Greens 3. See the Admin Services test report for query plans, reporting limits and visual evidence. Phase 7G awaits approval.

Phase 7G closed on 2026-11-29. All 46 closure references passed, and the verification index reconciles all 307 Admin Services references. Phase 8 awaits approval. See the Admin Services test report for live and isolated evidence, retained Test Mode evidence, screenshot comparison and outstanding project requirements.

## Phase 8 integration

Phase 8 integration closed with current Maven, production build, API health and disposable restart coverage, plus retained genuine provider and desktop/mobile evidence. The three implemented Payment requirements were verified. See docs/INTEGRATION_TEST_REPORT.md and docs/PHASE_8_REQUIREMENT_RECONCILIATION.md. Phase 9 awaits approval and the external payment-method gate remains open.

## Phase 9 verification

A clean frontend installation or isolated backend package build is recorded in the Phase 9 closeout. Live backend cutover requires separate approval. See docs/FINAL_PROJECT_REPORT.md in the FreshMart project root.
