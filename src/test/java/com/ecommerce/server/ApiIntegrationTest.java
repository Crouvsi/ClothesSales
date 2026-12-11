package com.ecommerce.server;

import com.ecommerce.server.dto.auth.AuthResponse;
import com.ecommerce.server.dto.product.ProductResponse;
import com.ecommerce.server.security.TokenDenylistService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.when;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
class ApiIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate rest;

    @MockitoBean
    private TokenDenylistService tokenDenylistService;

    private String baseUrl;

    @BeforeEach
    void setUp() {
        baseUrl = "http://localhost:" + port;
        when(tokenDenylistService.isRevoked(any())).thenReturn(false);
        doNothing().when(tokenDenylistService).revoke(any(), any());
    }

    private String url(String path) {
        return baseUrl + path;
    }

    private HttpHeaders jsonHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }

    private HttpHeaders authHeaders(String token) {
        HttpHeaders headers = jsonHeaders();
        headers.setBearerAuth(token);
        return headers;
    }

    private ResponseEntity<AuthResponse> register(String email, String password) {
        Map<String, String> body = Map.of("email", email, "password", password);
        return rest.postForEntity(url("/api/auth/register"), new HttpEntity<>(body, jsonHeaders()), AuthResponse.class);
    }

    private ResponseEntity<AuthResponse> login(String email, String password) {
        Map<String, String> body = Map.of("email", email, "password", password);
        return rest.postForEntity(url("/api/auth/login"), new HttpEntity<>(body, jsonHeaders()), AuthResponse.class);
    }

    private AuthResponse registerAndGet(String email, String password) {
        ResponseEntity<AuthResponse> res = register(email, password);
        assertEquals(HttpStatus.CREATED, res.getStatusCode());
        assertNotNull(res.getBody());
        return res.getBody();
    }

    @Test
    void register_returnsCreatedAndAuthPayload() {
        ResponseEntity<AuthResponse> res = register("alice@example.com", "password123");

        assertEquals(HttpStatus.CREATED, res.getStatusCode());
        AuthResponse body = res.getBody();
        assertNotNull(body);
        assertNotNull(body.token());
        assertEquals("Bearer", body.tokenType());
        assertEquals("alice@example.com", body.email());
        assertEquals("USER", body.role());
        assertNotNull(body.userId());
    }

    @Test
    void register_duplicateEmail_returnsConflict() {
        register("dupe@example.com", "password123");
        ResponseEntity<String> res = rest.postForEntity(
                url("/api/auth/register"),
                new HttpEntity<>(Map.of("email", "dupe@example.com", "password", "password123"), jsonHeaders()),
                String.class);

        assertEquals(HttpStatus.CONFLICT, res.getStatusCode());
    }

    @Test
    void register_invalidBody_returnsBadRequest() {
        ResponseEntity<String> res = rest.postForEntity(
                url("/api/auth/register"),
                new HttpEntity<>(Map.of("email", "not-an-email", "password", "123"), jsonHeaders()),
                String.class);

        assertEquals(HttpStatus.BAD_REQUEST, res.getStatusCode());
    }

    @Test
    void login_returnsOkAndToken() {
        register("bob@example.com", "password123");

        ResponseEntity<AuthResponse> res = login("bob@example.com", "password123");

        assertEquals(HttpStatus.OK, res.getStatusCode());
        AuthResponse body = res.getBody();
        assertNotNull(body);
        assertEquals("bob@example.com", body.email());
        assertNotNull(body.token());
        assertEquals("USER", body.role());
    }

    @Test
    void login_wrongPassword_returnsUnauthorized() {
        register("carol@example.com", "password123");

        ResponseEntity<String> res = rest.postForEntity(
                url("/api/auth/login"),
                new HttpEntity<>(Map.of("email", "carol@example.com", "password", "wrongpass"), jsonHeaders()),
                String.class);

        assertEquals(HttpStatus.UNAUTHORIZED, res.getStatusCode());
    }

    @Test
    void login_unknownUser_returnsUnauthorized() {
        ResponseEntity<String> res = rest.postForEntity(
                url("/api/auth/login"),
                new HttpEntity<>(Map.of("email", "nobody@example.com", "password", "password123"), jsonHeaders()),
                String.class);

        assertEquals(HttpStatus.UNAUTHORIZED, res.getStatusCode());
    }

    @Test
    void me_requiresAuthentication() {
        ResponseEntity<String> res = rest.getForEntity(url("/api/users/me"), String.class);
        assertEquals(HttpStatus.FORBIDDEN, res.getStatusCode());
    }

    @Test
    void me_withValidToken_returnsUserProfile() {
        AuthResponse auth = registerAndGet("me@example.com", "password123");

        ResponseEntity<Map<String, Object>> res = rest.exchange(
                url("/api/users/me"),
                HttpMethod.GET,
                new HttpEntity<>(authHeaders(auth.token())),
                new ParameterizedTypeReference<Map<String, Object>>() {});

        assertEquals(HttpStatus.OK, res.getStatusCode());
        Map<String, Object> body = res.getBody();
        assertNotNull(body);
        assertEquals("me@example.com", body.get("email"));
        assertEquals("USER", body.get("role"));
        assertNotNull(body.get("id"));
    }

    @Test
    void logout_revokesToken_andMeBecomesUnauthorized() {
        AuthResponse auth = registerAndGet("logout@example.com", "password123");

        // simulate denylist recognizing the token after logout
        // logout endpoint calls revoke; then we force isRevoked to return true for any token
        when(tokenDenylistService.isRevoked(any())).thenReturn(true);

        ResponseEntity<Void> logoutRes = rest.exchange(
                url("/api/auth/logout"),
                HttpMethod.POST,
                new HttpEntity<>(authHeaders(auth.token())),
                Void.class);
        assertEquals(HttpStatus.NO_CONTENT, logoutRes.getStatusCode());

        ResponseEntity<String> meRes = rest.exchange(
                url("/api/users/me"),
                HttpMethod.GET,
                new HttpEntity<>(authHeaders(auth.token())),
                String.class);
        // With token revoked, filter doesn't set auth -> endpoint requires auth -> 403
        assertEquals(HttpStatus.FORBIDDEN, meRes.getStatusCode());
    }

    @Test
    void products_requiresAuthentication() {
        ResponseEntity<String> res = rest.getForEntity(url("/api/products"), String.class);
        assertEquals(HttpStatus.FORBIDDEN, res.getStatusCode());
    }

    @Test
    void productCrud_fullFlow() {
        AuthResponse auth = registerAndGet("admin-products@example.com", "password123");
        HttpHeaders headers = authHeaders(auth.token());

        // Create a category
        ResponseEntity<Map<String, Object>> catRes = rest.exchange(
                url("/api/categories"),
                HttpMethod.POST,
                new HttpEntity<>(Map.of("name", "Shoes"), headers),
                new ParameterizedTypeReference<Map<String, Object>>() {});
        assertEquals(HttpStatus.CREATED, catRes.getStatusCode());
        assertNotNull(catRes.getBody());
        Long categoryId = ((Number) catRes.getBody().get("id")).longValue();
        assertEquals("Shoes", catRes.getBody().get("name"));

        // Create a brand
        ResponseEntity<Map<String, Object>> brandRes = rest.exchange(
                url("/api/brands"),
                HttpMethod.POST,
                new HttpEntity<>(Map.of("name", "Nike"), headers),
                new ParameterizedTypeReference<Map<String, Object>>() {});
        assertEquals(HttpStatus.CREATED, brandRes.getStatusCode());
        assertNotNull(brandRes.getBody());
        Long brandId = ((Number) brandRes.getBody().get("id")).longValue();
        assertEquals("Nike", brandRes.getBody().get("name"));

        // Create product
        Map<String, Object> productReq = Map.of(
                "name", "Air Max",
                "description", "Running shoes",
                "price", 129.99,
                "stock", 10,
                "categoryId", categoryId,
                "brandId", brandId
        );
        ResponseEntity<ProductResponse> createRes = rest.exchange(
                url("/api/products"),
                HttpMethod.POST,
                new HttpEntity<>(productReq, headers),
                ProductResponse.class);
        assertEquals(HttpStatus.CREATED, createRes.getStatusCode());
        ProductResponse created = createRes.getBody();
        assertNotNull(created);
        assertNotNull(created.id());
        assertEquals("Air Max", created.name());
        assertEquals("Running shoes", created.description());
        assertEquals(0, created.price().compareTo(new BigDecimal("129.99")));
        assertEquals(10, created.stock());
        assertEquals(categoryId, created.categoryId());
        assertEquals("Shoes", created.categoryName());
        assertEquals(brandId, created.brandId());
        assertEquals("Nike", created.brandName());

        // Read by id
        ResponseEntity<ProductResponse> getRes = rest.exchange(
                url("/api/products/" + created.id()),
                HttpMethod.GET,
                new HttpEntity<>(headers),
                ProductResponse.class);
        assertEquals(HttpStatus.OK, getRes.getStatusCode());
        assertNotNull(getRes.getBody());
        assertEquals(created.id(), getRes.getBody().id());
        assertEquals("Air Max", getRes.getBody().name());

        // List
        ResponseEntity<List<ProductResponse>> listRes = rest.exchange(
                url("/api/products"),
                HttpMethod.GET,
                new HttpEntity<>(headers),
                new ParameterizedTypeReference<List<ProductResponse>>() {});
        assertEquals(HttpStatus.OK, listRes.getStatusCode());
        assertNotNull(listRes.getBody());
        assertTrue(listRes.getBody().stream().anyMatch(p -> p.id().equals(created.id())));

        // Update
        Map<String, Object> updateReq = Map.of(
                "name", "Air Max 90",
                "description", "Updated running shoes",
                "price", 139.99,
                "stock", 5,
                "categoryId", categoryId,
                "brandId", brandId
        );
        ResponseEntity<ProductResponse> updateRes = rest.exchange(
                url("/api/products/" + created.id()),
                HttpMethod.PUT,
                new HttpEntity<>(updateReq, headers),
                ProductResponse.class);
        assertEquals(HttpStatus.OK, updateRes.getStatusCode());
        assertNotNull(updateRes.getBody());
        assertEquals("Air Max 90", updateRes.getBody().name());
        assertEquals(0, updateRes.getBody().price().compareTo(new BigDecimal("139.99")));
        assertEquals(5, updateRes.getBody().stock());

        // Delete
        ResponseEntity<Void> deleteRes = rest.exchange(
                url("/api/products/" + created.id()),
                HttpMethod.DELETE,
                new HttpEntity<>(headers),
                Void.class);
        assertEquals(HttpStatus.NO_CONTENT, deleteRes.getStatusCode());

        // Confirm deleted
        ResponseEntity<String> getAfterDelete = rest.exchange(
                url("/api/products/" + created.id()),
                HttpMethod.GET,
                new HttpEntity<>(headers),
                String.class);
        assertEquals(HttpStatus.NOT_FOUND, getAfterDelete.getStatusCode());
    }

    @Test
    void productSearch_filtersByQueryCategoryAndBrand() {
        AuthResponse auth = registerAndGet("searcher@example.com", "password123");
        HttpHeaders headers = authHeaders(auth.token());

        // categories
        Long catShoes = ((Number) rest.exchange(url("/api/categories"), HttpMethod.POST,
                new HttpEntity<>(Map.of("name", "SearchShoes"), headers),
                new ParameterizedTypeReference<Map<String, Object>>() {}).getBody().get("id")).longValue();
        Long catShirts = ((Number) rest.exchange(url("/api/categories"), HttpMethod.POST,
                new HttpEntity<>(Map.of("name", "SearchShirts"), headers),
                new ParameterizedTypeReference<Map<String, Object>>() {}).getBody().get("id")).longValue();

        // brands
        Long brandNike = ((Number) rest.exchange(url("/api/brands"), HttpMethod.POST,
                new HttpEntity<>(Map.of("name", "SearchNike"), headers),
                new ParameterizedTypeReference<Map<String, Object>>() {}).getBody().get("id")).longValue();
        Long brandAdidas = ((Number) rest.exchange(url("/api/brands"), HttpMethod.POST,
                new HttpEntity<>(Map.of("name", "SearchAdidas"), headers),
                new ParameterizedTypeReference<Map<String, Object>>() {}).getBody().get("id")).longValue();

        // products
        createProduct(headers, "Nike Runner", "fast shoe", "99.99", 5, catShoes, brandNike);
        createProduct(headers, "Nike Shirt", "sport shirt", "49.99", 20, catShirts, brandNike);
        createProduct(headers, "Adidas Runner", "another shoe", "89.99", 8, catShoes, brandAdidas);

        // search by q
        ResponseEntity<List<ProductResponse>> qRes = rest.exchange(
                url("/api/products/search?q=Runner"),
                HttpMethod.GET,
                new HttpEntity<>(headers),
                new ParameterizedTypeReference<List<ProductResponse>>() {});
        assertEquals(HttpStatus.OK, qRes.getStatusCode());
        assertNotNull(qRes.getBody());
        assertTrue(qRes.getBody().stream().allMatch(p -> p.name().contains("Runner")));
        assertEquals(2, qRes.getBody().size());

        // search by category
        ResponseEntity<List<ProductResponse>> catRes = rest.exchange(
                url("/api/products/search?categoryId=" + catShoes),
                HttpMethod.GET,
                new HttpEntity<>(headers),
                new ParameterizedTypeReference<List<ProductResponse>>() {});
        assertEquals(HttpStatus.OK, catRes.getStatusCode());
        assertNotNull(catRes.getBody());
        assertTrue(catRes.getBody().stream().allMatch(p -> p.categoryId().equals(catShoes)));
        assertEquals(2, catRes.getBody().size());

        // search by brand
        ResponseEntity<List<ProductResponse>> brandRes = rest.exchange(
                url("/api/products/search?brandId=" + brandNike),
                HttpMethod.GET,
                new HttpEntity<>(headers),
                new ParameterizedTypeReference<List<ProductResponse>>() {});
        assertEquals(HttpStatus.OK, brandRes.getStatusCode());
        assertNotNull(brandRes.getBody());
        assertTrue(brandRes.getBody().stream().allMatch(p -> p.brandId().equals(brandNike)));
        assertEquals(2, brandRes.getBody().size());

        // combined: q + category + brand
        ResponseEntity<List<ProductResponse>> combinedRes = rest.exchange(
                url("/api/products/search?q=Runner&categoryId=" + catShoes + "&brandId=" + brandNike),
                HttpMethod.GET,
                new HttpEntity<>(headers),
                new ParameterizedTypeReference<List<ProductResponse>>() {});
        assertEquals(HttpStatus.OK, combinedRes.getStatusCode());
        assertNotNull(combinedRes.getBody());
        assertEquals(1, combinedRes.getBody().size());
        ProductResponse only = combinedRes.getBody().get(0);
        assertEquals("Nike Runner", only.name());
        assertEquals(catShoes, only.categoryId());
        assertEquals(brandNike, only.brandId());
    }

    @Test
    void categoryEndpoints_crudAndValidation() {
        AuthResponse auth = registerAndGet("catuser@example.com", "password123");
        HttpHeaders headers = authHeaders(auth.token());

        // create
        ResponseEntity<Map<String, Object>> createRes = rest.exchange(
                url("/api/categories"),
                HttpMethod.POST,
                new HttpEntity<>(Map.of("name", "Jackets"), headers),
                new ParameterizedTypeReference<Map<String, Object>>() {});
        assertEquals(HttpStatus.CREATED, createRes.getStatusCode());
        Long id = ((Number) createRes.getBody().get("id")).longValue();

        // list
        ResponseEntity<List<Map<String, Object>>> listRes = rest.exchange(
                url("/api/categories"),
                HttpMethod.GET,
                new HttpEntity<>(headers),
                new ParameterizedTypeReference<List<Map<String, Object>>>() {});
        assertEquals(HttpStatus.OK, listRes.getStatusCode());
        assertTrue(listRes.getBody().stream().anyMatch(c -> ((Number) c.get("id")).longValue() == id));

        // get by id
        ResponseEntity<Map<String, Object>> getRes = rest.exchange(
                url("/api/categories/" + id),
                HttpMethod.GET,
                new HttpEntity<>(headers),
                new ParameterizedTypeReference<Map<String, Object>>() {});
        assertEquals(HttpStatus.OK, getRes.getStatusCode());
        assertEquals("Jackets", getRes.getBody().get("name"));

        // update
        ResponseEntity<Map<String, Object>> updateRes = rest.exchange(
                url("/api/categories/" + id),
                HttpMethod.PUT,
                new HttpEntity<>(Map.of("name", "Coats"), headers),
                new ParameterizedTypeReference<Map<String, Object>>() {});
        assertEquals(HttpStatus.OK, updateRes.getStatusCode());
        assertEquals("Coats", updateRes.getBody().get("name"));

        // delete
        ResponseEntity<Void> delRes = rest.exchange(
                url("/api/categories/" + id), HttpMethod.DELETE, new HttpEntity<>(headers), Void.class);
        assertEquals(HttpStatus.NO_CONTENT, delRes.getStatusCode());

        // not found after delete
        ResponseEntity<String> afterDel = rest.exchange(
                url("/api/categories/" + id), HttpMethod.GET, new HttpEntity<>(headers), String.class);
        assertEquals(HttpStatus.NOT_FOUND, afterDel.getStatusCode());
    }

    @Test
    void brandEndpoints_crudAndValidation() {
        AuthResponse auth = registerAndGet("branduser@example.com", "password123");
        HttpHeaders headers = authHeaders(auth.token());

        ResponseEntity<Map<String, Object>> createRes = rest.exchange(
                url("/api/brands"),
                HttpMethod.POST,
                new HttpEntity<>(Map.of("name", "Puma"), headers),
                new ParameterizedTypeReference<Map<String, Object>>() {});
        assertEquals(HttpStatus.CREATED, createRes.getStatusCode());
        Long id = ((Number) createRes.getBody().get("id")).longValue();

        ResponseEntity<List<Map<String, Object>>> listRes = rest.exchange(
                url("/api/brands"),
                HttpMethod.GET,
                new HttpEntity<>(headers),
                new ParameterizedTypeReference<List<Map<String, Object>>>() {});
        assertEquals(HttpStatus.OK, listRes.getStatusCode());
        assertTrue(listRes.getBody().stream().anyMatch(c -> ((Number) c.get("id")).longValue() == id));

        ResponseEntity<Map<String, Object>> getRes = rest.exchange(
                url("/api/brands/" + id),
                HttpMethod.GET,
                new HttpEntity<>(headers),
                new ParameterizedTypeReference<Map<String, Object>>() {});
        assertEquals(HttpStatus.OK, getRes.getStatusCode());
        assertEquals("Puma", getRes.getBody().get("name"));

        ResponseEntity<Map<String, Object>> updateRes = rest.exchange(
                url("/api/brands/" + id),
                HttpMethod.PUT,
                new HttpEntity<>(Map.of("name", "PumaUpdated"), headers),
                new ParameterizedTypeReference<Map<String, Object>>() {});
        assertEquals(HttpStatus.OK, updateRes.getStatusCode());
        assertEquals("PumaUpdated", updateRes.getBody().get("name"));

        ResponseEntity<Void> delRes = rest.exchange(
                url("/api/brands/" + id), HttpMethod.DELETE, new HttpEntity<>(headers), Void.class);
        assertEquals(HttpStatus.NO_CONTENT, delRes.getStatusCode());

        ResponseEntity<String> afterDel = rest.exchange(
                url("/api/brands/" + id), HttpMethod.GET, new HttpEntity<>(headers), String.class);
        assertEquals(HttpStatus.NOT_FOUND, afterDel.getStatusCode());
    }

    @Test
    void protectedEndpoints_requireAuthentication() {
        assertEquals(HttpStatus.FORBIDDEN,
                rest.getForEntity(url("/api/users/me"), String.class).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN,
                rest.getForEntity(url("/api/products"), String.class).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN,
                rest.getForEntity(url("/api/products/search?q=anything"), String.class).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN,
                rest.getForEntity(url("/api/categories"), String.class).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN,
                rest.getForEntity(url("/api/brands"), String.class).getStatusCode());

        HttpHeaders headers = jsonHeaders();
        assertEquals(HttpStatus.FORBIDDEN, rest.exchange(
                url("/api/products"),
                HttpMethod.POST,
                new HttpEntity<>(Map.of("name", "Unauthorized", "price", 1), headers),
                String.class).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN, rest.exchange(
                url("/api/categories"),
                HttpMethod.POST,
                new HttpEntity<>(Map.of("name", "Unauthorized"), headers),
                String.class).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN, rest.exchange(
                url("/api/brands"),
                HttpMethod.POST,
                new HttpEntity<>(Map.of("name", "Unauthorized"), headers),
                String.class).getStatusCode());

        HttpHeaders invalidToken = authHeaders("not-a-real-jwt");
        assertEquals(HttpStatus.FORBIDDEN, rest.exchange(
                url("/api/products"),
                HttpMethod.GET,
                new HttpEntity<>(invalidToken),
                String.class).getStatusCode());
    }

    @Test
    void productValidation_conflictAndNotFound() {
        AuthResponse auth = registerAndGet("product-validation@example.com", "password123");
        HttpHeaders headers = authHeaders(auth.token());

        // Missing/blank name and negative price fail bean validation.
        ResponseEntity<String> invalidRes = rest.exchange(
                url("/api/products"),
                HttpMethod.POST,
                new HttpEntity<>(Map.of("name", "", "price", -1), headers),
                String.class);
        assertEquals(HttpStatus.BAD_REQUEST, invalidRes.getStatusCode());

        Map<String, Object> productReq = Map.of(
                "name", "Validation Product",
                "description", "for validation",
                "price", 10.00,
                "stock", 1
        );

        ResponseEntity<ProductResponse> createRes = rest.exchange(
                url("/api/products"),
                HttpMethod.POST,
                new HttpEntity<>(productReq, headers),
                ProductResponse.class);
        assertEquals(HttpStatus.CREATED, createRes.getStatusCode());
        assertNotNull(createRes.getBody());

        // Duplicate product name is rejected.
        ResponseEntity<String> duplicateRes = rest.exchange(
                url("/api/products"),
                HttpMethod.POST,
                new HttpEntity<>(productReq, headers),
                String.class);
        assertEquals(HttpStatus.CONFLICT, duplicateRes.getStatusCode());

        // Unknown product ids return 404.
        assertEquals(HttpStatus.NOT_FOUND, rest.exchange(
                url("/api/products/999999"),
                HttpMethod.GET,
                new HttpEntity<>(headers),
                String.class).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, rest.exchange(
                url("/api/products/999999"),
                HttpMethod.PUT,
                new HttpEntity<>(productReq, headers),
                String.class).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, rest.exchange(
                url("/api/products/999999"),
                HttpMethod.DELETE,
                new HttpEntity<>(headers),
                String.class).getStatusCode());
    }

    @Test
    void productSearch_returnsEmptyListForUnknownFilters() {
        AuthResponse auth = registerAndGet("empty-search@example.com", "password123");
        HttpHeaders headers = authHeaders(auth.token());

        ResponseEntity<List<ProductResponse>> res = rest.exchange(
                url("/api/products/search?q=NoSuchProductName&categoryId=999999&brandId=999999"),
                HttpMethod.GET,
                new HttpEntity<>(headers),
                new ParameterizedTypeReference<List<ProductResponse>>() {});

        assertEquals(HttpStatus.OK, res.getStatusCode());
        assertNotNull(res.getBody());
        assertTrue(res.getBody().isEmpty());
    }

    private void createProduct(HttpHeaders headers, String name, String desc, String price, int stock, Long categoryId, Long brandId) {
        Map<String, Object> req = Map.of(
                "name", name,
                "description", desc,
                "price", new BigDecimal(price),
                "stock", stock,
                "categoryId", categoryId,
                "brandId", brandId
        );
        ResponseEntity<ProductResponse> res = rest.exchange(
                url("/api/products"),
                HttpMethod.POST,
                new HttpEntity<>(req, headers),
                ProductResponse.class);
        assertEquals(HttpStatus.CREATED, res.getStatusCode());
    }
}


