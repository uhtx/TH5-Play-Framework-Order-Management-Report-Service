package controllers;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import play.libs.Json;
import play.mvc.Controller;
import play.mvc.Http;
import play.mvc.Result;
import security.Db;
import security.JwtUtil;

import java.math.BigDecimal;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;

public class OrderController extends Controller {

    private Result requireToken(Http.Request request) {
        String authorization = request.getHeaders().get("Authorization").orElse("");
        if (!authorization.startsWith("Bearer ")) {
            return unauthorized(message("Thiếu Bearer token."));
        }
        try {
            JwtUtil.verify(authorization.substring(7).trim());
            return null;
        } catch (Exception e) {
            return unauthorized(message("Token không hợp lệ hoặc hết hạn."));
        }
    }

    public Result health() {
        return ok(Json.newObject().put("service", "order-service").put("status", "ok"));
    }

    public Result list(Http.Request request) {
        Result rejected = requireToken(request);
        if (rejected != null) return rejected;

        try (Connection c = Db.connection();
             PreparedStatement ps = c.prepareStatement(
                 "SELECT id,customer_name,customer_email,total_amount,status,created_at,updated_at " +
                 "FROM orders ORDER BY id DESC");
             ResultSet rs = ps.executeQuery()) {
            ArrayNode arr = Json.newArray();
            while (rs.next()) arr.add(orderRow(rs));
            return ok(arr);
        } catch (Exception e) {
            e.printStackTrace();
            return internalServerError(message("Không thể đọc danh sách đơn hàng."));
        }
    }

    public Result get(Long id, Http.Request request) {
        Result rejected = requireToken(request);
        if (rejected != null) return rejected;
        if (id == null || id <= 0) return badRequest(message("id phải là số nguyên dương."));

        try (Connection c = Db.connection()) {
            ObjectNode order = findOrder(c, id);
            if (order == null) return notFound(message("Không tìm thấy đơn hàng."));
            order.set("items", findItems(c, id));
            return ok(order);
        } catch (Exception e) {
            e.printStackTrace();
            return internalServerError(message("Không thể đọc đơn hàng."));
        }
    }

    public Result create(Http.Request request) {
        Result rejected = requireToken(request);
        if (rejected != null) return rejected;

        JsonNode body = request.body().asJson();
        String validation = validateCreate(body);
        if (validation != null) return badRequest(message(validation));

        String token = request.getHeaders().get("Authorization").orElse("").substring(7).trim();
        List<ProductSnapshot> products = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;

        try {
            for (JsonNode item : body.get("items")) {
                long productId = item.get("product_id").asLong();
                int quantity = item.get("quantity").asInt();
                ProductSnapshot product = ProductClient.getProduct(token, productId);
                if (product == null) return notFound(message("Không tìm thấy sản phẩm: " + productId));
                if (product.stock < quantity) {
                    return badRequest(message("Không đủ tồn kho cho sản phẩm: " + product.name +
                        ". Tồn kho: " + product.stock + ", yêu cầu: " + quantity + "."));
                }
                BigDecimal itemTotal = product.price.multiply(BigDecimal.valueOf(quantity));
                products.add(new ProductSnapshot(product.id, product.name, product.price, product.stock, quantity, itemTotal));
                total = total.add(itemTotal);
            }

            try (Connection c = Db.connection()) {
                c.setAutoCommit(false);
                try {
                    long orderId;
                    try (PreparedStatement ps = c.prepareStatement(
                            "INSERT INTO orders(customer_name,customer_email,total_amount,status) VALUES(?,?,?,?)",
                            Statement.RETURN_GENERATED_KEYS)) {
                        ps.setString(1, body.get("customer_name").asText().trim());
                        if (body.hasNonNull("customer_email")) ps.setString(2, body.get("customer_email").asText().trim());
                        else ps.setNull(2, Types.VARCHAR);
                        ps.setBigDecimal(3, total);
                        ps.setString(4, "pending");
                        ps.executeUpdate();
                        try (ResultSet keys = ps.getGeneratedKeys()) {
                            if (!keys.next()) throw new SQLException("Không lấy được ID đơn hàng.");
                            orderId = keys.getLong(1);
                        }
                    }

                    try (PreparedStatement ps = c.prepareStatement(
                            "INSERT INTO order_items(order_id,product_id,product_name,quantity,unit_price,total_price) VALUES(?,?,?,?,?,?)")) {
                        for (ProductSnapshot p : products) {
                            ps.setLong(1, orderId);
                            ps.setLong(2, p.id);
                            ps.setString(3, p.name);
                            ps.setInt(4, p.requestedQuantity);
                            ps.setBigDecimal(5, p.price);
                            ps.setBigDecimal(6, p.itemTotal);
                            ps.addBatch();
                        }
                        ps.executeBatch();
                    }

                    List<ProductSnapshot> decremented = new ArrayList<>();
                    try {
                        for (ProductSnapshot p : products) {
                            boolean changed = ProductClient.decrementStock(token, p.id, p.requestedQuantity);
                            if (!changed) throw new SQLException("Không thể cập nhật tồn kho sản phẩm " + p.id);
                            decremented.add(p);
                        }
                    } catch (Exception stockError) {
                        for (ProductSnapshot p : decremented) {
                            try { ProductClient.incrementStock(token, p.id, p.requestedQuantity); } catch (Exception ignored) {}
                        }
                        throw stockError;
                    }
                    c.commit();
                    ObjectNode created = findOrder(c, orderId);
                    created.set("items", findItems(c, orderId));
                    return created(created);
                } catch (Exception e) {
                    try { c.rollback(); } catch (SQLException ignored) {}
                    throw e;
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
            return internalServerError(message("Không thể tạo đơn hàng."));
        }
    }

    public Result update(Long id, Http.Request request) {
        Result rejected = requireToken(request);
        if (rejected != null) return rejected;
        if (id == null || id <= 0) return badRequest(message("id phải là số nguyên dương."));

        JsonNode body = request.body().asJson();
        if (body == null || !body.isObject() || !body.hasNonNull("status")) {
            return badRequest(message("status là bắt buộc."));
        }
        String status = body.get("status").asText().trim();
        if (!List.of("pending", "completed", "cancelled").contains(status)) {
            return badRequest(message("status chỉ được pending, completed hoặc cancelled."));
        }

        try (Connection c = Db.connection()) {
            String currentStatus;
            try (PreparedStatement find = c.prepareStatement("SELECT status FROM orders WHERE id=?")) {
                find.setLong(1, id);
                try (ResultSet rs = find.executeQuery()) {
                    if (!rs.next()) return notFound(message("Không tìm thấy đơn hàng."));
                    currentStatus = rs.getString(1);
                }
            }
            if ("completed".equals(currentStatus) || "cancelled".equals(currentStatus))
                return badRequest(message("Không thể thay đổi trạng thái sau khi đơn hàng đã completed hoặc cancelled."));
            try (PreparedStatement ps = c.prepareStatement("UPDATE orders SET status=? WHERE id=?")) {
                ps.setString(1, status);
                ps.setLong(2, id);
                ps.executeUpdate();
            }
            return get(id, request);
        } catch (Exception e) {
            e.printStackTrace();
            return internalServerError(message("Không thể cập nhật trạng thái đơn hàng."));
        }
    }

    public Result delete(Long id, Http.Request request) {
        Result rejected = requireToken(request);
        if (rejected != null) return rejected;
        if (id == null || id <= 0) return badRequest(message("id phải là số nguyên dương."));

        try (Connection c = Db.connection();
             PreparedStatement ps = c.prepareStatement("DELETE FROM orders WHERE id=?")) {
            ps.setLong(1, id);
            if (ps.executeUpdate() == 0) return notFound(message("Không tìm thấy đơn hàng."));
            return ok(message("Xóa đơn hàng thành công."));
        } catch (Exception e) {
            e.printStackTrace();
            return internalServerError(message("Không thể xóa đơn hàng."));
        }
    }

    private String validateCreate(JsonNode b) {
        if (b == null || !b.isObject()) return "Body phải là JSON object.";
        if (!b.hasNonNull("customer_name") || !b.get("customer_name").isTextual()
                || b.get("customer_name").asText().trim().isEmpty()) return "customer_name là bắt buộc.";
        if (b.get("customer_name").asText().trim().length() > 255) return "customer_name tối đa 255 ký tự.";
        if (b.hasNonNull("customer_email") && !b.get("customer_email").isTextual()) return "customer_email phải là chuỗi hoặc null.";
        if (!b.hasNonNull("items") || !b.get("items").isArray() || b.get("items").size() == 0) return "items phải là mảng và không được rỗng.";
        for (JsonNode item : b.get("items")) {
            if (!item.isObject() || !item.hasNonNull("product_id") || !item.hasNonNull("quantity")) return "Mỗi item cần product_id và quantity.";
            if (!item.get("product_id").canConvertToLong() || item.get("product_id").asLong() <= 0) return "product_id phải là số nguyên dương.";
            if (!item.get("quantity").canConvertToInt() || item.get("quantity").asInt() <= 0) return "quantity phải là số nguyên dương.";
        }
        return null;
    }

    private ObjectNode findOrder(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT id,customer_name,customer_email,total_amount,status,created_at,updated_at FROM orders WHERE id=?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? orderRow(rs) : null;
            }
        }
    }

    private ArrayNode findItems(Connection c, long orderId) throws SQLException {
        ArrayNode arr = Json.newArray();
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT id,order_id,product_id,product_name,quantity,unit_price,total_price FROM order_items WHERE order_id=? ORDER BY id")) {
            ps.setLong(1, orderId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) arr.add(itemRow(rs));
            }
        }
        return arr;
    }

    private ObjectNode orderRow(ResultSet rs) throws SQLException {
        ObjectNode n = Json.newObject();
        n.put("id", rs.getLong("id"));
        n.put("customer_name", rs.getString("customer_name"));
        String email = rs.getString("customer_email");
        if (email == null) n.putNull("customer_email"); else n.put("customer_email", email);
        n.put("total_amount", rs.getBigDecimal("total_amount"));
        n.put("status", rs.getString("status"));
        Timestamp created = rs.getTimestamp("created_at");
        Timestamp updated = rs.getTimestamp("updated_at");
        if (created != null) n.put("created_at", created.toString());
        if (updated != null) n.put("updated_at", updated.toString());
        return n;
    }

    private ObjectNode itemRow(ResultSet rs) throws SQLException {
        ObjectNode n = Json.newObject();
        n.put("id", rs.getLong("id"));
        n.put("order_id", rs.getLong("order_id"));
        n.put("product_id", rs.getLong("product_id"));
        n.put("product_name", rs.getString("product_name"));
        n.put("quantity", rs.getInt("quantity"));
        n.put("unit_price", rs.getBigDecimal("unit_price"));
        n.put("total_price", rs.getBigDecimal("total_price"));
        return n;
    }

    private ObjectNode message(String text) {
        return Json.newObject().put("message", text);
    }

    private static final class ProductSnapshot {
        final long id; final String name; final BigDecimal price; final int stock; final int requestedQuantity; final BigDecimal itemTotal;
        ProductSnapshot(long id, String name, BigDecimal price, int stock, int requestedQuantity, BigDecimal itemTotal) {
            this.id = id; this.name = name; this.price = price; this.stock = stock; this.requestedQuantity = requestedQuantity; this.itemTotal = itemTotal;
        }
    }

    private static final class ProductClient {
        static boolean decrementStock(String token, long productId, int quantity) throws Exception {
            return changeStock(token, productId, "decrement", quantity);
        }

        static boolean incrementStock(String token, long productId, int quantity) throws Exception {
            return changeStock(token, productId, "increment", quantity);
        }

        private static boolean changeStock(String token, long productId, String field, int quantity) throws Exception {
            String baseUrl = com.typesafe.config.ConfigFactory.load().getString("product.service.base-url");
            JsonNode body = Json.newObject().put(field, quantity);
            java.net.http.HttpRequest req = java.net.http.HttpRequest.newBuilder()
                .uri(java.net.URI.create(baseUrl + "/products/" + productId))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .PUT(java.net.http.HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();
            java.net.http.HttpResponse<String> response = java.net.http.HttpClient.newHttpClient()
                .send(req, java.net.http.HttpResponse.BodyHandlers.ofString());
            return response.statusCode() >= 200 && response.statusCode() < 300;
        }

        static ProductSnapshot getProduct(String token, long productId) throws Exception {
            String baseUrl = com.typesafe.config.ConfigFactory.load().getString("product.service.base-url");
            java.net.http.HttpRequest req = java.net.http.HttpRequest.newBuilder()
                .uri(java.net.URI.create(baseUrl + "/products/" + productId))
                .header("Authorization", "Bearer " + token)
                .GET().build();
            java.net.http.HttpResponse<String> response = java.net.http.HttpClient.newHttpClient()
                .send(req, java.net.http.HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) return null;
            JsonNode p = Json.parse(response.body());
            return new ProductSnapshot(
                p.get("id").asLong(),
                p.get("name").asText(),
                p.get("price").decimalValue(),
                p.get("quantity").asInt(),
                0,
                BigDecimal.ZERO
            );
        }
    }
}
