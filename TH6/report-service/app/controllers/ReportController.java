package controllers;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.typesafe.config.ConfigFactory;
import play.libs.Json;
import play.mvc.Controller;
import play.mvc.Http;
import play.mvc.Result;
import security.Db;
import security.JwtUtil;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.*;
import java.util.HashMap;
import java.util.Map;

public class ReportController extends Controller {
    private final HttpClient http = HttpClient.newHttpClient();

    public Result health() {
        return ok(Json.newObject().put("service", "report-service").put("status", "ok"));
    }

    public Result summary(Http.Request request) {
        Result rejected = requireToken(request);
        if (rejected != null) return rejected;
        try {
            syncData(request);
            try (Connection c = Db.connection()) {
                ObjectNode out = Json.newObject();
                out.put("total_stock", sumInt(c, "SELECT COALESCE(SUM(stock_quantity),0) FROM product_reports"));
                out.put("total_sold", sumInt(c, "SELECT COALESCE(SUM(sold_quantity),0) FROM product_reports"));
                out.put("revenue", sumDecimal(c, "SELECT COALESCE(SUM(revenue),0) FROM product_reports"));
                out.put("cost", sumDecimal(c, "SELECT COALESCE(SUM(cost),0) FROM product_reports"));
                out.put("profit", sumDecimal(c, "SELECT COALESCE(SUM(profit),0) FROM product_reports"));
                out.put("currency", "VND");
                return ok(out);
            }
        } catch (Exception e) {
            return internalServerError(message("Không thể tạo báo cáo tổng hợp: " + e.getMessage()));
        }
    }

    public Result products(Http.Request request) {
        Result rejected = requireToken(request);
        if (rejected != null) return rejected;
        try {
            syncData(request);
            try (Connection c = Db.connection();
                 PreparedStatement ps = c.prepareStatement("SELECT product_id,product_name,stock_quantity,sold_quantity,revenue,cost,profit,updated_at FROM product_reports ORDER BY product_id DESC");
                 ResultSet rs = ps.executeQuery()) {
                ArrayNode arr = Json.newArray();
                while (rs.next()) arr.add(productRow(rs));
                return ok(arr);
            }
        } catch (Exception e) {
            return internalServerError(message("Không thể tạo báo cáo theo sản phẩm: " + e.getMessage()));
        }
    }

    public Result orders(Http.Request request) {
        Result rejected = requireToken(request);
        if (rejected != null) return rejected;
        try {
            syncData(request);
            try (Connection c = Db.connection();
                 PreparedStatement ps = c.prepareStatement("SELECT order_id,customer_name,customer_email,total_amount,status,created_at,updated_at FROM order_reports ORDER BY order_id DESC");
                 ResultSet rs = ps.executeQuery()) {
                ArrayNode arr = Json.newArray();
                while (rs.next()) arr.add(orderRow(rs));
                return ok(arr);
            }
        } catch (Exception e) {
            return internalServerError(message("Không thể tạo báo cáo theo đơn hàng: " + e.getMessage()));
        }
    }

    public Result product(Long id, Http.Request request) {
        Result rejected = requireToken(request);
        if (rejected != null) return rejected;
        if (id == null || id <= 0) return badRequest(message("id phải là số nguyên dương."));
        try {
            syncData(request);
            try (Connection c = Db.connection();
                 PreparedStatement ps = c.prepareStatement(
                     "SELECT product_id,product_name,stock_quantity,sold_quantity,revenue,cost,profit,updated_at FROM product_reports WHERE product_id=?")) {
                ps.setLong(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) return notFound(message("Không tìm thấy báo cáo sản phẩm."));
                    return ok(productRow(rs));
                }
            }
        } catch (Exception e) {
            return internalServerError(message("Không thể đọc báo cáo sản phẩm: " + e.getMessage()));
        }
    }

    public Result order(Long id, Http.Request request) {
        Result rejected = requireToken(request);
        if (rejected != null) return rejected;
        if (id == null || id <= 0) return badRequest(message("id phải là số nguyên dương."));
        try {
            syncData(request);
            try (Connection c = Db.connection();
                 PreparedStatement ps = c.prepareStatement(
                     "SELECT order_id,customer_name,customer_email,total_amount,status,created_at,updated_at FROM order_reports WHERE order_id=?")) {
                ps.setLong(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) return notFound(message("Không tìm thấy báo cáo đơn hàng."));
                    return ok(orderRow(rs));
                }
            }
        } catch (Exception e) {
            return internalServerError(message("Không thể đọc báo cáo đơn hàng: " + e.getMessage()));
        }
    }

    public Result createOrders(Http.Request request) {
        Result rejected = requireToken(request);
        if (rejected != null) return rejected;
        try {
            SyncStats stats = syncData(request);
            return ok(Json.newObject()
                .put("message", "Tạo báo cáo đơn hàng thành công.")
                .put("orders", stats.orders));
        } catch (Exception e) {
            return internalServerError(message("Không thể tạo báo cáo đơn hàng: " + e.getMessage()));
        }
    }

    public Result createProducts(Http.Request request) {
        Result rejected = requireToken(request);
        if (rejected != null) return rejected;
        try {
            SyncStats stats = syncData(request);
            return ok(Json.newObject()
                .put("message", "Tạo báo cáo sản phẩm thành công.")
                .put("products", stats.products));
        } catch (Exception e) {
            return internalServerError(message("Không thể tạo báo cáo sản phẩm: " + e.getMessage()));
        }
    }

    public Result sync(Http.Request request) {
        Result rejected = requireToken(request);
        if (rejected != null) return rejected;
        try {
            SyncStats stats = syncData(request);
            return ok(Json.newObject()
                .put("message", "Đồng bộ dữ liệu báo cáo thành công.")
                .put("products", stats.products)
                .put("orders", stats.orders)
                .put("completed_order_items", stats.items));
        } catch (Exception e) {
            return internalServerError(message("Không thể đồng bộ dữ liệu báo cáo: " + e.getMessage()));
        }
    }

    private SyncStats syncData(Http.Request request) throws Exception {
        String token = bearerToken(request);
        JsonNode products = getFromService("product.service.base-url", "/products", token);
        JsonNode orders = getFromService("order.service.base-url", "/orders", token);
        JsonNode items = getFromService("order.service.base-url", "/order_items", token);

        Map<Long, JsonNode> productMap = new HashMap<>();
        try (Connection c = Db.connection()) {
            c.setAutoCommit(false);
            try (PreparedStatement reset = c.prepareStatement(
                "UPDATE product_reports SET sold_quantity=0,revenue=0,cost=0,profit=0")) {
                reset.executeUpdate();
            }

            if (products.isArray()) {
                for (JsonNode p : products) {
                    long id = p.get("id").asLong();
                    productMap.put(id, p);
                    try (PreparedStatement ps = c.prepareStatement(
                        "INSERT INTO product_reports(product_id,product_name,stock_quantity,sold_quantity,revenue,cost,profit) VALUES(?,?,?,?,?,?,?) " +
                        "ON DUPLICATE KEY UPDATE product_name=VALUES(product_name),stock_quantity=VALUES(stock_quantity)," +
                        "sold_quantity=0,revenue=0,cost=0,profit=0")) {
                        ps.setLong(1, id);
                        ps.setString(2, p.get("name").asText());
                        ps.setInt(3, p.get("quantity").asInt());
                        ps.setInt(4, 0);
                        ps.setBigDecimal(5, BigDecimal.ZERO);
                        BigDecimal costPrice = p.hasNonNull("cost_price") ? p.get("cost_price").decimalValue() : BigDecimal.ZERO;
                        ps.setBigDecimal(6, BigDecimal.ZERO);
                        ps.setBigDecimal(7, BigDecimal.ZERO);
                        ps.executeUpdate();
                    }
                }
            }

            int completedItems = 0;
            if (orders.isArray()) {
                for (JsonNode o : orders) {
                    try (PreparedStatement ps = c.prepareStatement(
                        "INSERT INTO order_reports(order_id,customer_name,customer_email,total_amount,status,created_at,updated_at) VALUES(?,?,?,?,?,?,?) " +
                        "ON DUPLICATE KEY UPDATE customer_name=VALUES(customer_name),customer_email=VALUES(customer_email)," +
                        "total_amount=VALUES(total_amount),status=VALUES(status),created_at=VALUES(created_at),updated_at=VALUES(updated_at)")) {
                        ps.setLong(1, o.get("id").asLong());
                        ps.setString(2, o.get("customer_name").asText());
                        if (o.hasNonNull("customer_email")) ps.setString(3, o.get("customer_email").asText()); else ps.setNull(3, Types.VARCHAR);
                        ps.setBigDecimal(4, o.get("total_amount").decimalValue());
                        ps.setString(5, o.get("status").asText());
                        setTimestamp(ps, 6, o.get("created_at"));
                        setTimestamp(ps, 7, o.get("updated_at"));
                        ps.executeUpdate();
                    }
                }
            }

            if (items.isArray()) {
                for (JsonNode item : items) {
                    long orderId = item.get("order_id").asLong();
                    JsonNode order = findById(orders, orderId);
                    if (order == null || !"completed".equalsIgnoreCase(order.get("status").asText())) continue;
                    long productId = item.get("product_id").asLong();
                    int qty = item.get("quantity").asInt();
                    BigDecimal revenue = item.get("total_price").decimalValue();
                    JsonNode p = productMap.get(productId);
                    BigDecimal costPrice = p != null && p.hasNonNull("cost_price") ? p.get("cost_price").decimalValue() : BigDecimal.ZERO;
                    BigDecimal cost = costPrice.multiply(BigDecimal.valueOf(qty));
                    BigDecimal profit = revenue.subtract(cost);
                    try (PreparedStatement ps = c.prepareStatement(
                        "UPDATE product_reports SET sold_quantity=sold_quantity+?, revenue=revenue+?, cost=cost+?, profit=profit+? WHERE product_id=?")) {
                        ps.setInt(1, qty);
                        ps.setBigDecimal(2, revenue);
                        ps.setBigDecimal(3, cost);
                        ps.setBigDecimal(4, profit);
                        ps.setLong(5, productId);
                        ps.executeUpdate();
                    }
                    completedItems++;
                }
            }
            c.commit();
            return new SyncStats(products.isArray() ? products.size() : 0, orders.isArray() ? orders.size() : 0, completedItems);
        }
    }

    private JsonNode getFromService(String configKey, String path, String token) throws Exception {
        String base = ConfigFactory.load().getString(configKey);
        HttpRequest req = HttpRequest.newBuilder()
            .uri(URI.create(base + path))
            .header("Authorization", "Bearer " + token)
            .header("Accept", "application/json")
            .GET().build();
        HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() != 200) throw new IllegalStateException("Service trả HTTP " + res.statusCode() + " cho " + path);
        return Json.parse(res.body());
    }

    private Result requireToken(Http.Request request) {
        String auth = request.getHeaders().get("Authorization").orElse("");
        if (!auth.startsWith("Bearer ")) return unauthorized(message("Thiếu Bearer token."));
        try { JwtUtil.verify(auth.substring(7).trim()); return null; }
        catch (Exception e) { return unauthorized(message("Token không hợp lệ hoặc hết hạn.")); }
    }

    private String bearerToken(Http.Request request) {
        return request.getHeaders().get("Authorization").orElse("").substring(7).trim();
    }

    private int sumInt(Connection c, String sql) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql); ResultSet rs = ps.executeQuery()) { rs.next(); return rs.getInt(1); }
    }

    private BigDecimal sumDecimal(Connection c, String sql) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql); ResultSet rs = ps.executeQuery()) { rs.next(); return rs.getBigDecimal(1); }
    }

    private ObjectNode productRow(ResultSet rs) throws SQLException {
        ObjectNode n = Json.newObject();
        n.put("product_id", rs.getLong("product_id"));
        n.put("product_name", rs.getString("product_name"));
        n.put("stock_quantity", rs.getInt("stock_quantity"));
        n.put("sold_quantity", rs.getInt("sold_quantity"));
        n.put("revenue", rs.getBigDecimal("revenue"));
        n.put("cost", rs.getBigDecimal("cost"));
        n.put("profit", rs.getBigDecimal("profit"));
        Timestamp t = rs.getTimestamp("updated_at"); if (t != null) n.put("updated_at", t.toString());
        return n;
    }

    private ObjectNode orderRow(ResultSet rs) throws SQLException {
        ObjectNode n = Json.newObject();
        n.put("order_id", rs.getLong("order_id"));
        n.put("customer_name", rs.getString("customer_name"));
        if (rs.getString("customer_email") == null) n.putNull("customer_email"); else n.put("customer_email", rs.getString("customer_email"));
        n.put("total_amount", rs.getBigDecimal("total_amount"));
        n.put("status", rs.getString("status"));
        Timestamp created = rs.getTimestamp("created_at"); if (created != null) n.put("created_at", created.toString());
        Timestamp updated = rs.getTimestamp("updated_at"); if (updated != null) n.put("updated_at", updated.toString());
        return n;
    }

    private void setTimestamp(PreparedStatement ps, int index, JsonNode node) throws SQLException {
        if (node == null || node.isNull()) ps.setNull(index, Types.TIMESTAMP); else ps.setTimestamp(index, Timestamp.valueOf(node.asText().replace("Z", "").replace("T", " ")));
    }

    private JsonNode findById(JsonNode array, long id) {
        if (array != null && array.isArray()) for (JsonNode n : array) if (n.get("id").asLong() == id) return n;
        return null;
    }

    private ObjectNode message(String s) { return Json.newObject().put("message", s); }

    private static final class SyncStats {
        final int products, orders, items;
        SyncStats(int products, int orders, int items) { this.products = products; this.orders = orders; this.items = items; }
    }
}
