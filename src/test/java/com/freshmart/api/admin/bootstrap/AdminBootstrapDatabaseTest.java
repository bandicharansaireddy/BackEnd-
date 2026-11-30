package com.freshmart.api.admin.bootstrap;

import com.freshmart.api.auth.JwtTokenService;
import jakarta.servlet.http.Cookie;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "FRESHMART_ADMIN_DB_TEST", matches = "true")
class AdminBootstrapDatabaseTest {
    private static final String ORIGIN = "http://localhost:5173";
    private static final String PASSWORD = "Fixture-Only56!";

    @Autowired com.freshmart.api.admin.business.BusinessReportService reports;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactionManager;
    @Autowired JdbcTemplate db;
    @Autowired PasswordEncoder passwords;
    @Autowired Validator validator;
    @Autowired MockMvc mvc;
    @Autowired JwtTokenService tokens;

    @DynamicPropertySource
    static void guard(DynamicPropertyRegistry registry) {
        String url = System.getenv("DB_URL");
        if (url == null || !url.matches("jdbc:mysql://127[.]0[.]0[.]1:33316/freshmart_payment_7b_[a-z0-9]+(?:[?].*)?")) {
            throw new IllegalStateException("Use a new isolated freshmart_payment_7b_* schema on 33316.");
        }
        registry.add("spring.datasource.url", () -> url);
    }

    @Test
    void validatesBootstrapAndEnforcesAdminSessionsAcrossExistingRoutes() throws Exception {
        assertEquals(0, adminCount());
        configured(false, "fixtureadmin", "admin@example.test", PASSWORD).run(null);
        assertEquals(0, adminCount());
        for (String[] fields : List.of(
                new String[]{"", "", ""},
                new String[]{"!invalid", "admin@example.test", PASSWORD},
                new String[]{"fixtureadmin", "not-email", PASSWORD},
                new String[]{"fixtureadmin", "admin@example.test", "short"})) {
            assertThrows(IllegalStateException.class, () -> configured(true, fields[0], fields[1], fields[2]).run(null));
            assertEquals(0, adminCount());
        }
        mvc.perform(post("/api/users/register").contentType("application/json")
                .content("{\"username\":\"fixturecustomer\",\"email\":\"customer@example.test\",\"password\":\""+PASSWORD+"\",\"role\":\"ADMIN\"}"))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.role").value("CUSTOMER"));
        assertThrows(IllegalStateException.class,
            () -> configured(true, "FIXTURECUSTOMER", "admin@example.test", PASSWORD).run(null));
        assertThrows(IllegalStateException.class,
            () -> configured(true, "fixtureadmin", "CUSTOMER@example.test", PASSWORD).run(null));
        assertEquals(0, adminCount());

        var startup = Executors.newFixedThreadPool(2);
        try {
            var first = startup.submit(() -> configured(true, "fixtureadmin", "admin@example.test", PASSWORD).run(null));
            var second = startup.submit(() -> configured(true, "fixtureadmin2", "admin2@example.test", PASSWORD).run(null));
            first.get(15, TimeUnit.SECONDS);
            second.get(15, TimeUnit.SECONDS);
        } finally {
            startup.shutdownNow();
        }
        assertEquals(1, adminCount());
        var adminUsername = db.queryForObject("SELECT username FROM users WHERE role='ADMIN'", String.class);
        var originalHash = db.queryForObject("SELECT password_hash FROM users WHERE role='ADMIN'", String.class);
        assertTrue(passwords.matches(PASSWORD, originalHash));
        configured(true, "replacement", "replace@example.test", "Another-Fixture56!").run(null);
        assertEquals(1, adminCount());
        assertTrue(originalHash.equals(db.queryForObject("SELECT password_hash FROM users WHERE role='ADMIN'", String.class)), "Existing administrator hash changed");

        mvc.perform(login("fixturecustomer", PASSWORD, true)).andExpect(status().isForbidden())
            .andExpect(jsonPath("$.message").value("Access denied")).andExpect(header().doesNotExist("Set-Cookie"));
        mvc.perform(login(adminUsername, "wrong-password", true)).andExpect(status().isUnauthorized())
            .andExpect(header().doesNotExist("Set-Cookie"));
        mvc.perform(login("unknown", PASSWORD, true)).andExpect(status().isUnauthorized());
        mvc.perform(login("", PASSWORD, true)).andExpect(status().isBadRequest());
        mvc.perform(login(adminUsername, "", true)).andExpect(status().isBadRequest());
        mvc.perform(post("/api/auth/login").header("Origin","http://localhost:5999")
                .contentType("application/json").content(loginBody(adminUsername,PASSWORD,true)))
            .andExpect(status().isForbidden());
        var customer = mvc.perform(login("fixturecustomer", PASSWORD, false)).andExpect(status().isOk()).andReturn();
        var admin = mvc.perform(login(adminUsername, PASSWORD, true)).andExpect(status().isOk())
            .andExpect(jsonPath("$.role").value("ADMIN")).andExpect(jsonPath("$.accessToken").doesNotExist()).andReturn();
        Cookie customerAccess = customer.getResponse().getCookie("authToken");
        Cookie adminAccess = admin.getResponse().getCookie("authToken");
        assertNotNull(customerAccess);
        assertNotNull(adminAccess);
        assertTrue(adminAccess.isHttpOnly());

        for (String prefix : List.of("/api/admin","/admin")) {
            for (var route : List.of(
                new String[]{"GET","/dashboard","200"},new String[]{"GET","/users","200"},
                new String[]{"GET","/orders","200"},new String[]{"POST","/products","400"},
                new String[]{"POST","/products/add","400"},new String[]{"DELETE","/products/delete","400"},
                new String[]{"PUT","/products/1","400"},new String[]{"DELETE","/products/999999","404"},
                new String[]{"POST","/categories","400"},new String[]{"PATCH","/orders/999999/status","400"})) {
                var method = org.springframework.http.HttpMethod.valueOf(route[0]);
                String path = prefix + route[1];
                mvc.perform(request(method,path).contentType("application/json").content("{}"))
                    .andExpect(status().isUnauthorized());
                mvc.perform(request(method,path).header("Origin",ORIGIN).cookie(customerAccess)
                        .contentType("application/json").content("{}")).andExpect(status().isForbidden());
                mvc.perform(request(method,path).header("Origin",ORIGIN).cookie(adminAccess)
                        .contentType("application/json").content("{}")).andExpect(status().is(Integer.parseInt(route[2])));
            }
        }
        mvc.perform(options("/api/admin/dashboard").header("Origin",ORIGIN).header("Access-Control-Request-Method","GET"))
            .andExpect(status().isOk()).andExpect(header().string("Access-Control-Allow-Origin",ORIGIN));
        mvc.perform(delete("/api/admin/products/999999").cookie(adminAccess))
            .andExpect(status().isForbidden());

        verifyBusinessReports(adminAccess, customerAccess);
        verifyProductContracts(adminAccess, customerAccess);

        var claims = tokens.parse(adminAccess.getValue());
        var expired = tokens.issueSession(Long.valueOf(claims.getSubject()), adminUsername, "ADMIN",
            claims.getId(), Instant.now().minusSeconds(120), 5);
        mvc.perform(get("/api/admin/dashboard").header("Authorization","Bearer "+expired))
            .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/dashboard").header("Authorization","Bearer "+adminAccess.getValue()+"invalid"))
            .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/logout").header("Origin",ORIGIN).cookie(adminAccess,
                admin.getResponse().getCookie("freshmart_refresh")))
            .andExpect(status().isNoContent()).andExpect(cookie().maxAge("authToken",0))
            .andExpect(cookie().maxAge("freshmart_refresh",0));
        mvc.perform(get("/api/admin/dashboard").cookie(adminAccess)).andExpect(status().isUnauthorized());
        for (String path : List.of("/daily?date=2024-02-29","/monthly?month=2&year=2024","/yearly?year=2024","/overall")) {
            mvc.perform(get("/api/admin/business"+path).cookie(adminAccess)).andExpect(status().isUnauthorized());
            mvc.perform(get("/admin/business"+path).header("Authorization","Bearer "+expired)).andExpect(status().isUnauthorized());
            mvc.perform(get("/api/admin/business"+path).header("Authorization","Bearer "+adminAccess.getValue()+"invalid"))
                .andExpect(status().isUnauthorized());
        }
        mvc.perform(delete("/admin/products/delete").param("productId","1").header("Origin",ORIGIN).cookie(adminAccess))
            .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/admin/products/add").header("Authorization","Bearer "+expired)
                .contentType("application/json").content("{}")).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/admin/products/delete").param("productId","1")
                .header("Authorization","Bearer "+adminAccess.getValue()+"invalid")).andExpect(status().isUnauthorized());
        verifyRevokedAdminRouteMatrix(adminAccess, expired);
        mvc.perform(login(adminUsername, PASSWORD, true)).andExpect(status().isOk());
        mvc.perform(get("/api/auth/me").cookie(customerAccess)).andExpect(status().isOk())
            .andExpect(jsonPath("$.role").value("CUSTOMER"));

        Cookie returningAdmin = mvc.perform(login(adminUsername, PASSWORD, true)).andReturn().getResponse().getCookie("authToken");
        verifyUserManagement(returningAdmin, customerAccess);
        String remainingAdmin = db.queryForObject("SELECT username FROM users WHERE role='ADMIN' AND active=TRUE",String.class);
        db.update("UPDATE users SET active=FALSE WHERE role='ADMIN'");
        configured(true, "replacement", "replace@example.test", PASSWORD).run(null);
        assertEquals(1, adminCount());
        mvc.perform(login(remainingAdmin, PASSWORD, true)).andExpect(status().isUnauthorized());
    }

    private void verifyRevokedAdminRouteMatrix(Cookie revoked, String expired) throws Exception {
        String[][] routes = {
            {"GET","/dashboard"},{"GET","/orders"},{"GET","/users"},{"POST","/categories"},
            {"POST","/products"},{"POST","/products/add"},{"PUT","/products/999999"},
            {"DELETE","/products/999999"},{"DELETE","/products/delete?productId=999999"},
            {"PATCH","/orders/999999/status"},{"GET","/user/getbyid?userId=999999"},
            {"PATCH","/user/modify"},{"GET","/business/daily?date=2026-11-27"},
            {"GET","/business/monthly?month=11&year=2026"},{"GET","/business/yearly?year=2026"},
            {"GET","/business/overall"}
        };
        for (String prefix : List.of("/api/admin","/admin")) for (String[] route : routes) {
            var method = org.springframework.http.HttpMethod.valueOf(route[0]);
            String path = prefix + route[1];
            mvc.perform(request(method,path).header("Origin",ORIGIN).cookie(revoked)
                .contentType("application/json").content("{}")).andExpect(status().isUnauthorized());
            for (String token : List.of(expired, revoked.getValue()+"invalid"))
                mvc.perform(request(method,path).header("Authorization","Bearer "+token)
                    .contentType("application/json").content("{}")).andExpect(status().isUnauthorized());
        }
    }

    private void verifyProductContracts(Cookie admin, Cookie customer) throws Exception {
        long category = db.queryForObject("SELECT MIN(id) FROM categories", Long.class);
        String valid = """
            {"categoryId":%d,"name":"Phase 7D fixture","description":"Test description",
             "priceInr":17.35,"unit":"bunch","stockQuantity":12,"imageUrl":"https://example.test/product.png"}
            """.formatted(category);
        for (String body : List.of("{", "{}", valid.replace("Phase 7D fixture","   "),
                valid.replace("Test description","   "), valid.replace("17.35","0"), valid.replace("17.35","-1"),
                valid.replace("17.35","17.351"), valid.replace(":12",":-1"), valid.replace(":12",":1.5"),
                valid.replace(":12",":null"), valid.replace("https://example.test/product.png",""),
                valid.replace("https://example.test/product.png","file:///tmp/image.png"),
                valid.replace("bunch"," "))) {
            mvc.perform(post("/admin/products/add").header("Origin",ORIGIN).cookie(admin)
                .contentType("application/json").content(body)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").isString());
        }
        mvc.perform(post("/admin/products/add").header("Origin",ORIGIN).cookie(admin)
            .contentType("application/json").content(valid.replace(":"+category+",",":999999,")))
            .andExpect(status().isNotFound());
        mvc.perform(post("/admin/products/add").cookie(admin).contentType("application/json").content(valid))
            .andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/products/add").header("Origin",ORIGIN).cookie(admin)
            .contentType("application/json").content(valid)).andExpect(status().isCreated())
            .andExpect(jsonPath("$.name").value("Phase 7D fixture"));
        long product = db.queryForObject("SELECT id FROM products WHERE name='Phase 7D fixture'", Long.class);
        assertEquals(new java.math.BigDecimal("17.35"), db.queryForObject(
            "SELECT price_inr FROM products WHERE id=?", java.math.BigDecimal.class, product));
        assertEquals("bunch", db.queryForObject("SELECT unit FROM products WHERE id=?",String.class,product));
        assertEquals("https://example.test/product.png", db.queryForObject(
            "SELECT image_url FROM product_images WHERE product_id=? AND position=0",String.class,product));
        mvc.perform(get("/api/public/products/"+product)).andExpect(status().isOk());
        mvc.perform(get("/api/products/"+product).cookie(customer)).andExpect(status().isOk());
        mvc.perform(delete("/admin/products/delete").param("productId","0").header("Origin",ORIGIN).cookie(admin))
            .andExpect(status().isBadRequest());
        mvc.perform(delete("/admin/products/delete").param("productId","999999").header("Origin",ORIGIN).cookie(admin))
            .andExpect(status().isNotFound());
        mvc.perform(delete("/admin/products/delete").param("productId",String.valueOf(product)).header("Origin",ORIGIN).cookie(admin))
            .andExpect(status().isNoContent());
        mvc.perform(get("/api/public/products/"+product)).andExpect(status().isNotFound());
        mvc.perform(get("/api/products/"+product).cookie(customer)).andExpect(status().isNotFound());
    }

    private void verifyBusinessReports(Cookie admin, Cookie customer) throws Exception {
        String path = "/api/admin/business";
        var routes = List.of("/daily?date=2024-02-29","/monthly?month=2&year=2024","/yearly?year=2024","/overall");
        for (String prefix : List.of(path,"/admin/business")) for (String route : routes) {
            mvc.perform(get(prefix+route)).andExpect(status().isUnauthorized());
            mvc.perform(get(prefix+route).cookie(customer)).andExpect(status().isForbidden());
            mvc.perform(get(prefix+route).cookie(admin)).andExpect(status().isOk());
        }
        for (String invalid : List.of("/daily","/daily?date=2023-02-29","/daily?date=2024-02-30","/daily?date=29-02-2024",
                "/monthly","/monthly?month=0&year=2024","/monthly?month=13&year=2024","/monthly?month=2",
                "/monthly?month=x&year=2024","/yearly","/yearly?year=0","/yearly?year=10000","/yearly?year=x"))
            mvc.perform(get(path+invalid).cookie(admin)).andExpect(status().isBadRequest());

        long buyer = db.queryForObject("SELECT id FROM users WHERE username='fixturecustomer'",Long.class);
        long fruit = db.queryForObject("SELECT MIN(p.id) FROM products p JOIN categories c ON c.id=p.category_id WHERE c.name='Fruit'",Long.class);
        long greens = db.queryForObject("SELECT MIN(p.id) FROM products p JOIN categories c ON c.id=p.category_id WHERE c.name='Greens'",Long.class);
        long start = Instant.parse("2024-02-28T18:30:00Z").getEpochSecond();
        long end = Instant.parse("2024-02-29T18:30:00Z").getEpochSecond();
        long first = reportOrder(buyer,"SUCCESS","PAID","169.35",start);
        long second = reportOrder(buyer,"SUCCESS","PAID","60.10",end-1);
        long prior = reportOrder(buyer,"SUCCESS","PAID","51.00",start-1);
        long next = reportOrder(buyer,"SUCCESS","PAID","52.00",end);
        long yearEnd = reportOrder(buyer,"SUCCESS","PAID","53.00",Instant.parse("2024-12-31T18:29:59Z").getEpochSecond());
        long following = reportOrder(buyer,"SUCCESS","PAID","54.00",Instant.parse("2024-12-31T18:30:00Z").getEpochSecond());
        long undated = reportOrder(buyer,"SUCCESS","PAID","55.00",null);
        long pending = reportOrder(buyer,"PENDING","CHECKOUT_READY","400.00",start);
        long review = reportOrder(buyer,"PENDING","REVIEW","500.00",start);
        long failed = reportOrder(buyer,"FAILED","SIGNATURE_FAILED","600.00",start);
        long demo = reportOrder(buyer,"PLACED","DEMO_UNPAID","700.00",start);
        long cancelled = reportOrder(buyer,"CANCELLED","PAID","800.00",start);
        var fixtureIds = List.of(first, second, prior, next, yearEnd, following, undated, pending, review, failed, demo, cancelled);
        try {
            reportItem(first, fruit, 2);
            reportItem(first, greens, 3);
            reportItem(second, greens, 1);
            for (long order : List.of(prior,next,yearEnd,following,undated,pending,review,failed,demo,cancelled)) reportItem(order, fruit, 1);
            db.update("UPDATE orders SET razorpay_payment_id='pay_ReportFixture' WHERE id=?",first);
            db.update("UPDATE orders SET payment_receipt='fixture-report-review',razorpay_payment_id='pay_ReportReview' WHERE id=?",review);
            var baselineProduct = db.queryForMap("SELECT active,price_inr FROM products WHERE id=?",greens);
            try {
                db.update("UPDATE products SET active=FALSE,price_inr=987.65 WHERE id=?",greens);
                mvc.perform(get(path+"/daily").param("date","2024-02-29").cookie(admin)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.timeZone").value("Asia/Kolkata"))
                    .andExpect(jsonPath("$.startInclusive").value("2024-02-28T18:30:00Z"))
                    .andExpect(jsonPath("$.endExclusive").value("2024-02-29T18:30:00Z"))
                    .andExpect(jsonPath("$.totalRevenueInr").value("229.45"))
                    .andExpect(jsonPath("$.categories[0].name").value("Fruit"))
                    .andExpect(jsonPath("$.categories[0].quantitySold").value(2))
                    .andExpect(jsonPath("$.categories[1].name").value("Greens"))
                    .andExpect(jsonPath("$.categories[1].quantitySold").value(4));
                mvc.perform(get(path+"/monthly?month=2&year=2024").cookie(admin))
                    .andExpect(jsonPath("$.totalRevenueInr").value("280.45"));
                mvc.perform(get(path+"/monthly?month=12&year=2024").cookie(admin))
                    .andExpect(jsonPath("$.totalRevenueInr").value("53.00"));
                mvc.perform(get(path+"/yearly?year=2024").cookie(admin))
                    .andExpect(jsonPath("$.totalRevenueInr").value("385.45"));
                mvc.perform(get(path+"/yearly?year=2025").cookie(admin))
                    .andExpect(jsonPath("$.totalRevenueInr").value("54.00"));
                mvc.perform(get(path+"/yearly?year=9999").cookie(admin)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalRevenueInr").value("0.00")).andExpect(jsonPath("$.categories").isEmpty());
                var independent = db.queryForObject("SELECT SUM(total_inr) FROM orders WHERE status='SUCCESS' AND payment_status='PAID'",java.math.BigDecimal.class);
                mvc.perform(get(path+"/overall").cookie(admin)).andExpect(jsonPath("$.totalRevenueInr").value(independent.toPlainString()));
                mvc.perform(get("/api/admin/dashboard").cookie(admin))
                    .andExpect(jsonPath("$.collectedRevenueInr").value(independent.toPlainString()))
                    .andExpect(jsonPath("$.undatedPaidOrders").value(1)).andExpect(jsonPath("$.demoOrderTotalInr").doesNotExist());
                var reportRead = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
                reportRead.setReadOnly(true);
                reportRead.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
                var worker = Executors.newSingleThreadExecutor();
                try {
                    reportRead.executeWithoutResult(tx -> {
                        assertEquals(independent,db.queryForObject(
                            "SELECT SUM(total_inr) FROM orders WHERE status='SUCCESS' AND payment_status='PAID'",
                            java.math.BigDecimal.class));
                        try {
                            worker.submit(() -> db.update("UPDATE orders SET status='SUCCESS',payment_status='PAID' WHERE id=?",pending))
                                .get(10,TimeUnit.SECONDS);
                        } catch (Exception ex) {
                            throw new AssertionError("Concurrent fixture completion failed",ex);
                        }
                        var snap = reports.report("Overall",null,null);
                        assertEquals(independent,snap.totalRevenueInr());
                        assertEquals(7,snap.categories().stream().filter(c -> c.name().equals("Fruit")).findFirst().orElseThrow().quantitySold());
                    });
                    var latest = reports.report("Overall",null,null);
                    assertEquals(independent.add(new java.math.BigDecimal("400.00")), latest.totalRevenueInr());
                    assertEquals(8,latest.categories().stream().filter(c -> c.name().equals("Fruit")).findFirst().orElseThrow().quantitySold());
                } finally {
                    worker.shutdownNow();
                }
            } finally {
                db.update("UPDATE products SET active=?,price_inr=? WHERE id=?",baselineProduct.get("active"),baselineProduct.get("price_inr"),greens);
            }
        } finally {
            for (long id : fixtureIds) db.update("DELETE FROM orders WHERE id=?",id);
        }
    }

    private long reportOrder(long buyer, String status, String payment, String amount, Long epoch) {
        var total = new java.math.BigDecimal(amount);
        db.update("""
            INSERT INTO orders(user_id,status,payment_status,subtotal_inr,delivery_fee_inr,total_inr,full_name,created_at,payment_verified_at)
            VALUES (?,?,?,?,40,?,'Report fixture','2020-01-01 00:00:00',FROM_UNIXTIME(?))
            """,buyer,status,payment,total.subtract(java.math.BigDecimal.valueOf(40)),total,epoch);
        return db.queryForObject("SELECT MAX(id) FROM orders WHERE user_id=?",Long.class,buyer);
    }

    private void reportItem(long order, long product, int quantity) {
        db.update("""
            INSERT INTO order_items(order_id,product_id,product_name,unit,unit_price_inr,quantity)
            VALUES (?,?,'Report fixture','each',10,?)
            """,order,product,quantity);
    }

    private void verifyUserManagement(Cookie admin, Cookie customer) throws Exception {
        long adminId = db.queryForObject("SELECT id FROM users WHERE role='ADMIN'", Long.class);
        long customerId = db.queryForObject("SELECT id FROM users WHERE username='fixturecustomer'", Long.class);
        var patch = "/api/admin/user/modify";
        var lookup = "/api/admin/user/getbyid";
        for (String prefix : List.of("/api/admin/user", "/admin/user")) {
            mvc.perform(get(prefix+"/getbyid").param("userId",Long.toString(customerId))).andExpect(status().isUnauthorized());
            mvc.perform(get(prefix+"/getbyid").param("userId",Long.toString(customerId)).cookie(customer)).andExpect(status().isForbidden());
            mvc.perform(patch(prefix+"/modify").contentType("application/json").content("{}")).andExpect(status().isUnauthorized());
            mvc.perform(patch(prefix+"/modify").header("Origin",ORIGIN).cookie(customer).contentType("application/json")
                .content(change(customerId,"\"role\":\"ADMIN\",\"confirmRoleChange\":true"))).andExpect(status().isForbidden());
        }
        mvc.perform(get(lookup).cookie(admin)).andExpect(status().isBadRequest());
        for (String id : List.of("0","-1","nope","9223372036854775808"))
            mvc.perform(get(lookup).param("userId",id).cookie(admin)).andExpect(status().isBadRequest());
        mvc.perform(get(lookup).param("userId","99999999").cookie(admin)).andExpect(status().isNotFound());
        mvc.perform(get(lookup).param("userId",Long.toString(adminId)).cookie(admin))
            .andExpect(status().isOk()).andExpect(jsonPath("$.role").value("ADMIN"));
        mvc.perform(get(lookup).param("userId",Long.toString(customerId)).cookie(admin))
            .andExpect(status().isOk()).andExpect(jsonPath("$.username").value("fixturecustomer"))
            .andExpect(jsonPath("$.joiningDate").exists()).andExpect(jsonPath("$.passwordHash").doesNotExist())
            .andExpect(jsonPath("$.accessToken").doesNotExist()).andExpect(jsonPath("$.refreshToken").doesNotExist());

        var before = db.queryForMap("SELECT username,email,role,password_hash,created_at,mobile FROM users WHERE id=?", adminId);
        mod(patch, admin, change(adminId,"\"username\":\"blockedname\",\"email\":\"blocked@example.test\",\"role\":\"CUSTOMER\",\"confirmRoleChange\":true"))
            .andExpect(status().isConflict());
        assertEquals(before, db.queryForMap("SELECT username,email,role,password_hash,created_at,mobile FROM users WHERE id=?", adminId));

        String existingAdminName = before.get("username").toString();
        String existingAdminEmail = before.get("email").toString();
        mod(patch, admin, change(customerId,"\"username\":\""+existingAdminName+"\"")).andExpect(status().isConflict());
        mod(patch, admin, change(customerId,"\"email\":\""+existingAdminEmail+"\"")).andExpect(status().isConflict());
        for (String props : List.of("\"username\":\" abcdef\"", "\"username\":\"short\"", "\"email\":\"bad\"",
                "\"email\":\"\"", "\"role\":\"OWNER\"", "\"role\":\"ADMIN\""))
            mod(patch, admin, change(customerId,props)).andExpect(status().isBadRequest());
        mod(patch, admin, change(99999999L,"\"username\":\"newname\"")).andExpect(status().isNotFound());
        mod(patch, admin, change(customerId,"\"username\":\"fixturecustomer\",\"email\":\"customer@example.test\"")).andExpect(status().isOk());
        mvc.perform(get("/api/auth/me").cookie(customer)).andExpect(status().isOk());
        var oldLogin = mvc.perform(login("fixturecustomer", PASSWORD, false)).andReturn();
        Cookie oldRefresh = oldLogin.getResponse().getCookie("freshmart_refresh");
        long cart = db.queryForObject("SELECT COALESCE(MAX(id),0) FROM carts",Long.class);
        db.update("INSERT INTO carts(user_id) VALUES (?)",customerId);
        long product = db.queryForObject("SELECT MIN(id) FROM products WHERE active=TRUE",Long.class);
        db.update("INSERT INTO cart_items(cart_id,product_id,quantity) SELECT id,?,2 FROM carts WHERE user_id=?",product,customerId);
        db.update("""
            INSERT INTO orders(user_id,status,payment_status,subtotal_inr,delivery_fee_inr,total_inr,full_name,razorpay_payment_id)
            VALUES (?,'SUCCESS','PAID',50,40,90,'Disposable customer','pay_Fixture7E')
            """, customerId);
        long paidOrder = db.queryForObject("SELECT id FROM orders WHERE user_id=?",Long.class,customerId);
        db.update("""
            INSERT INTO order_items(order_id,product_id,product_name,unit,unit_price_inr,quantity)
            VALUES (?,?,'Preserved fixture','each',50,1)
            """, paidOrder, product);
        var savedOrder = db.queryForMap("SELECT * FROM orders WHERE id=?",paidOrder);
        var savedItems = db.queryForList("SELECT * FROM order_items WHERE order_id=?",paidOrder);
        String otpId = java.util.UUID.randomUUID().toString();
        db.update("""
            INSERT INTO password_reset_otps(id,user_id,otp_hash,expires_at,verified_at)
            VALUES(?,?,?,DATE_ADD(CURRENT_TIMESTAMP, INTERVAL 5 MINUTE),CURRENT_TIMESTAMP)
            """, otpId, customerId, passwords.encode("123456"));
        String resetCredential = tokens.issueReset(customerId, otpId);
        db.execute("""
            CREATE TRIGGER phase7e_fixture_revoke_failure BEFORE UPDATE ON password_reset_otps FOR EACH ROW
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Isolated phase 7E fixture revocation failure'
            """);
        try {
            int failed = mod(patch,admin,change(customerId,"\"username\":\"rolledbackfixture\""))
                .andReturn().getResponse().getStatus();
            assertTrue(failed >= 400 && failed < 600);
            mvc.perform(get("/api/auth/me").cookie(customer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("fixturecustomer"));
            assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM password_reset_otps WHERE id=? AND consumed_at IS NULL",Integer.class,otpId));
        } finally {
            db.execute("DROP TRIGGER phase7e_fixture_revoke_failure");
        }
        var saved = db.queryForMap("SELECT password_hash,created_at,mobile FROM users WHERE id=?",customerId);
        mod("/admin/user/modify",admin,change(customerId,"\"username\":\"RenamedFixture\",\"email\":\"RENAMED@example.test\""))
            .andExpect(status().isOk()).andExpect(jsonPath("$.username").value("renamedfixture"));
        assertEquals(saved,db.queryForMap("SELECT password_hash,created_at,mobile FROM users WHERE id=?",customerId));
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM carts WHERE user_id=? AND id>?",Integer.class,customerId,cart));
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM password_reset_otps WHERE id=? AND consumed_at IS NOT NULL",Integer.class,otpId));
        mvc.perform(post("/api/auth/reset-password").contentType("application/json")
            .content("{\"resetToken\":\"" + resetCredential + "\",\"newPassword\":\"Fixture-New78!\"}"))
            .andExpect(status().isBadRequest());
        mvc.perform(login("fixturecustomer",PASSWORD,false)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/me").cookie(customer)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/refresh").header("Origin",ORIGIN).cookie(oldRefresh)).andExpect(status().isUnauthorized());
        Cookie renamed = mvc.perform(login("renamed@example.test",PASSWORD,false)).andExpect(status().isOk())
            .andReturn().getResponse().getCookie("authToken");
        mvc.perform(get("/api/cart/count").cookie(renamed)).andExpect(status().isOk()).andExpect(jsonPath("$.count").value(2));
        mvc.perform(get("/api/orders").cookie(renamed)).andExpect(status().isOk()).andExpect(jsonPath("$.content[0].id").value(paidOrder));
        mvc.perform(get("/api/orders").cookie(admin)).andExpect(status().isOk()).andExpect(jsonPath("$.content").isEmpty());
        assertEquals(savedOrder,db.queryForMap("SELECT * FROM orders WHERE id=?",paidOrder));
        assertEquals(savedItems,db.queryForList("SELECT * FROM order_items WHERE order_id=?",paidOrder));
        mvc.perform(get("/api/admin/dashboard").cookie(admin)).andExpect(status().isOk());
        verifyIdentityRaces(admin, customerId);
        mod(patch,admin,change(customerId,"\"role\":\"ADMIN\",\"confirmRoleChange\":true")).andExpect(status().isOk());
        Cookie promoted = mvc.perform(login("renamedfixture",PASSWORD,true)).andExpect(status().isOk())
            .andReturn().getResponse().getCookie("authToken");
        mvc.perform(get("/api/admin/dashboard").cookie(promoted)).andExpect(status().isOk());
        mod(patch,admin,change(customerId,"\"role\":\"CUSTOMER\",\"confirmRoleChange\":true")).andExpect(status().isOk());
        mvc.perform(get("/api/admin/dashboard").cookie(promoted)).andExpect(status().isUnauthorized());
        Cookie demoted = mvc.perform(login("renamedfixture",PASSWORD,false)).andExpect(status().isOk())
            .andReturn().getResponse().getCookie("authToken");
        mvc.perform(get("/api/admin/dashboard").cookie(demoted)).andExpect(status().isForbidden());
        mod(patch,admin,change(customerId,"\"role\":\"ADMIN\",\"confirmRoleChange\":true")).andExpect(status().isOk());
        Cookie secondAdmin = mvc.perform(login("renamedfixture",PASSWORD,true)).andExpect(status().isOk())
            .andReturn().getResponse().getCookie("authToken");
        var start = new java.util.concurrent.CyclicBarrier(2);
        var pool = Executors.newFixedThreadPool(2);
        try {
            String demote = "\"role\":\"CUSTOMER\",\"confirmRoleChange\":true";
            var first = pool.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return mod(patch, admin, change(adminId, demote)).andReturn().getResponse().getStatus();
            });
            var second = pool.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return mod(patch, secondAdmin, change(customerId, demote)).andReturn().getResponse().getStatus();
            });
            assertEquals(List.of(200,409), java.util.stream.Stream.of(first.get(20,TimeUnit.SECONDS),
                second.get(20,TimeUnit.SECONDS)).sorted().toList());
            assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM users WHERE role='ADMIN' AND active=TRUE",Integer.class));
        } finally {
            pool.shutdownNow();
        }
    }

    private void verifyIdentityRaces(Cookie admin, long subject) throws Exception {
        mvc.perform(post("/api/users/register").contentType("application/json")
            .content("{\"username\":\"otherfixture\",\"email\":\"otherfixture@example.test\",\"password\":\""+PASSWORD+"\"}"))
            .andExpect(status().isCreated());
        long other = db.queryForObject("SELECT id FROM users WHERE username='otherfixture'",Long.class);
        for (String properties : List.of("\"username\":\"racingname\"", "\"email\":\"racingmail@example.test\"")) {
            var responses = race(
                () -> mod("/api/admin/user/modify",admin,change(subject,properties)).andReturn(),
                () -> mod("/api/admin/user/modify",admin,change(other,properties)).andReturn());
            assertEquals(List.of(200,409),responses.stream().map(r -> r.getResponse().getStatus()).sorted().toList());
        }
        mod("/api/admin/user/modify",admin,change(subject,"\"username\":\"renamedfixture\",\"email\":\"renamed@example.test\""))
            .andExpect(status().isOk());
        var seed = mvc.perform(login("renamedfixture",PASSWORD,false)).andExpect(status().isOk()).andReturn();
        Cookie refresh = seed.getResponse().getCookie("freshmart_refresh");
        var refreshRace = race(
            () -> mvc.perform(post("/api/auth/refresh").header("Origin",ORIGIN).cookie(refresh)).andReturn(),
            () -> mod("/api/admin/user/modify",admin,change(subject,"\"email\":\"raceupdated@example.test\"")).andReturn());
        assertEquals(200,refreshRace.get(1).getResponse().getStatus());
        int refreshStatus = refreshRace.get(0).getResponse().getStatus();
        assertTrue(List.of(200,401).contains(refreshStatus));
        if (refreshStatus == 200) {
            Cookie rotated = refreshRace.get(0).getResponse().getCookie("authToken");
            mvc.perform(get("/api/auth/me").cookie(rotated)).andExpect(status().isUnauthorized());
        }
        var loginRace = race(
            () -> mvc.perform(login("renamedfixture",PASSWORD,false)).andReturn(),
            () -> mod("/api/admin/user/modify",admin,change(subject,"\"username\":\"racerename\"")).andReturn());
        assertEquals(200,loginRace.get(1).getResponse().getStatus());
        int loginStatus = loginRace.get(0).getResponse().getStatus();
        assertTrue(List.of(200,401).contains(loginStatus));
        if (loginStatus == 200) {
            Cookie stale = loginRace.get(0).getResponse().getCookie("authToken");
            mvc.perform(get("/api/auth/me").cookie(stale)).andExpect(status().isUnauthorized());
        }
        mod("/api/admin/user/modify",admin,change(subject,"\"username\":\"renamedfixture\"")).andExpect(status().isOk());
    }

    private static <T> List<T> race(java.util.concurrent.Callable<T> first, java.util.concurrent.Callable<T> second) throws Exception {
        var ready = new java.util.concurrent.CyclicBarrier(2);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var left = pool.submit(() -> { ready.await(10,TimeUnit.SECONDS); return first.call(); });
            var right = pool.submit(() -> { ready.await(10,TimeUnit.SECONDS); return second.call(); });
            return List.of(left.get(20,TimeUnit.SECONDS),right.get(20,TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
    }

    private org.springframework.test.web.servlet.ResultActions mod(String path, Cookie cookie, String body) throws Exception {
        return mvc.perform(patch(path).header("Origin",ORIGIN).cookie(cookie)
            .contentType("application/json").content(body));
    }

    private static String change(long id, String properties) {
        return "{\"userId\":" + id + "," + properties + "}";
    }

    private int adminCount() {
        return db.queryForObject("SELECT COUNT(*) FROM users WHERE role='ADMIN'",Integer.class);
    }

    private AdminBootstrap configured(boolean enabled, String username, String email, String password) {
        var env = new MockEnvironment().withProperty("FRESHMART_ADMIN_BOOTSTRAP_ENABLED", Boolean.toString(enabled))
            .withProperty("FRESHMART_ADMIN_USERNAME",username).withProperty("FRESHMART_ADMIN_EMAIL",email)
            .withProperty("FRESHMART_ADMIN_PASSWORD",password);
        return new AdminBootstrap(db,passwords,validator,env);
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder login(
            String username, String password, boolean admin) {
        return post("/api/auth/login").header("Origin",ORIGIN).contentType("application/json")
            .content(loginBody(username,password,admin));
    }

    private static String loginBody(String username, String password, boolean admin) {
        return "{\"username\":\""+username+"\",\"password\":\""+password+"\",\"admin\":"+admin+",\"role\":\"ADMIN\"}";
    }
}
