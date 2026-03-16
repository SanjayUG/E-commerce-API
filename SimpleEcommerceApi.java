import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.Executors;

/**
 * Single-file, minimal E-commerce API using only JDK classes.
 * Run from this folder:
 *   javac SimpleEcommerceApi.java
 *   java SimpleEcommerceApi
 *
 * Endpoints:
 *   GET  /products
 *   POST /products   body: {"name":"Laptop","price":900.0,"stock":5}
 *   GET  /orders
 *   POST /orders     body: {"items":[{"productId":1,"quantity":2}]}
 */
public class SimpleEcommerceApi {

    // ===== Simple in-memory models =====
    static class Product {
        int id;
        String name;
        double price;
        int stock;
    }

    static class OrderItem {
        int productId;
        int quantity;
        double price;
    }

    static class Order {
        int id;
        List<OrderItem> items = new ArrayList<>();
        double total;
    }

    // ===== In-memory "database" =====
    static Map<Integer, Product> products = new LinkedHashMap<>();
    static Map<Integer, Order> orders = new LinkedHashMap<>();
    static int productSeq = 1;
    static int orderSeq = 1;

    public static void main(String[] args) throws Exception {
        // Seed some example product
        Product p = new Product();
        p.id = productSeq++;
        p.name = "Sample Product";
        p.price = 100.0;
        p.stock = 10;
        products.put(p.id, p);

        HttpServer server = HttpServer.create(new InetSocketAddress(8000), 0);
        server.createContext("/products", new ProductsHandler());
        server.createContext("/orders", new OrdersHandler());
        server.setExecutor(Executors.newFixedThreadPool(4));
        System.out.println("Server running on http://localhost:8000");
        server.start();
    }

    // ===== Handlers =====

    // /products
    static class ProductsHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            try {
                String method = exchange.getRequestMethod();
                if ("GET".equalsIgnoreCase(method)) {
                    handleGet(exchange);
                } else if ("POST".equalsIgnoreCase(method)) {
                    handlePost(exchange);
                } else {
                    sendJson(exchange, 405, "{\"error\":\"Method not allowed\"}");
                }
            } catch (Exception e) {
                e.printStackTrace();
                sendJson(exchange, 500, "{\"error\":\"Server error\"}");
            }
        }

        private void handleGet(HttpExchange exchange) throws IOException {
            StringBuilder sb = new StringBuilder();
            sb.append("[");
            boolean first = true;
            for (Product p : products.values()) {
                if (!first) sb.append(",");
                first = false;
                sb.append("{")
                  .append("\"id\":").append(p.id).append(",")
                  .append("\"name\":\"").append(escape(p.name)).append("\",")
                  .append("\"price\":").append(p.price).append(",")
                  .append("\"stock\":").append(p.stock)
                  .append("}");
            }
            sb.append("]");
            sendJson(exchange, 200, sb.toString());
        }

        private void handlePost(HttpExchange exchange) throws IOException {
            String body = readBody(exchange);
            // Very naive JSON parsing: expects {"name":"...","price":123.45,"stock":10}
            String name = getJsonString(body, "name");
            Double price = getJsonDouble(body, "price");
            Integer stock = getJsonInt(body, "stock");

            if (name == null || price == null || stock == null) {
                sendJson(exchange, 400, "{\"error\":\"Invalid product JSON\"}");
                return;
            }

            Product p = new Product();
            p.id = productSeq++;
            p.name = name;
            p.price = price;
            p.stock = stock;
            products.put(p.id, p);

            String json = "{"
                    + "\"id\":" + p.id + ","
                    + "\"name\":\"" + escape(p.name) + "\","
                    + "\"price\":" + p.price + ","
                    + "\"stock\":" + p.stock
                    + "}";
            sendJson(exchange, 201, json);
        }
    }

    // /orders
    static class OrdersHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            try {
                String method = exchange.getRequestMethod();
                if ("POST".equalsIgnoreCase(method)) {
                    handlePost(exchange);
                } else if ("GET".equalsIgnoreCase(method)) {
                    handleGet(exchange);
                } else {
                    sendJson(exchange, 405, "{\"error\":\"Method not allowed\"}");
                }
            } catch (Exception e) {
                e.printStackTrace();
                sendJson(exchange, 500, "{\"error\":\"Server error\"}");
            }
        }

        // List all orders
        private void handleGet(HttpExchange exchange) throws IOException {
            StringBuilder sb = new StringBuilder();
            sb.append("[");
            boolean firstOrder = true;
            for (Order o : orders.values()) {
                if (!firstOrder) sb.append(",");
                firstOrder = false;
                sb.append("{");
                sb.append("\"id\":").append(o.id).append(",");
                sb.append("\"total\":").append(o.total).append(",");
                sb.append("\"items\":[");
                boolean firstItem = true;
                for (OrderItem it : o.items) {
                    if (!firstItem) sb.append(",");
                    firstItem = false;
                    sb.append("{")
                      .append("\"productId\":").append(it.productId).append(",")
                      .append("\"quantity\":").append(it.quantity).append(",")
                      .append("\"price\":").append(it.price)
                      .append("}");
                }
                sb.append("]");
                sb.append("}");
            }
            sb.append("]");
            sendJson(exchange, 200, sb.toString());
        }

        // Create order: expects {"items":[{"productId":1,"quantity":2},...]}
        private void handlePost(HttpExchange exchange) throws IOException {
            String body = readBody(exchange);
            List<Map<String, Integer>> itemsReq = parseItemsArray(body);
            if (itemsReq == null || itemsReq.isEmpty()) {
                sendJson(exchange, 400, "{\"error\":\"Invalid order JSON\"}");
                return;
            }

            Order order = new Order();
            order.id = orderSeq++;

            // inventory check
            for (Map<String, Integer> itReq : itemsReq) {
                Integer pid = itReq.get("productId");
                Integer qty = itReq.get("quantity");
                if (pid == null || qty == null || qty <= 0) {
                    sendJson(exchange, 400, "{\"error\":\"Invalid item\"}");
                    return;
                }
                Product p = products.get(pid);
                if (p == null) {
                    sendJson(exchange, 400, "{\"error\":\"Product not found: " + pid + "\"}");
                    return;
                }
                if (p.stock < qty) {
                    sendJson(exchange, 400, "{\"error\":\"Not enough stock for product " + pid + "\"}");
                    return;
                }
            }

            // Deduct stock and build order
            for (Map<String, Integer> itReq : itemsReq) {
                int pid = itReq.get("productId");
                int qty = itReq.get("quantity");
                Product p = products.get(pid);
                p.stock -= qty;

                OrderItem oi = new OrderItem();
                oi.productId = pid;
                oi.quantity = qty;
                oi.price = p.price;
                order.items.add(oi);
                order.total += oi.price * oi.quantity;
            }

            orders.put(order.id, order);

            // Build response JSON
            StringBuilder sb = new StringBuilder();
            sb.append("{");
            sb.append("\"id\":").append(order.id).append(",");
            sb.append("\"total\":").append(order.total).append(",");
            sb.append("\"items\":[");
            boolean firstItem = true;
            for (OrderItem it : order.items) {
                if (!firstItem) sb.append(",");
                firstItem = false;
                sb.append("{")
                  .append("\"productId\":").append(it.productId).append(",")
                  .append("\"quantity\":").append(it.quantity).append(",")
                  .append("\"price\":").append(it.price)
                  .append("}");
            }
            sb.append("]");
            sb.append("}");

            sendJson(exchange, 201, sb.toString());
        }
    }

    // ===== Utility methods =====

    private static void sendJson(HttpExchange ex, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static String readBody(HttpExchange ex) throws IOException {
        InputStream is = ex.getRequestBody();
        byte[] buf = is.readAllBytes();
        return new String(buf, StandardCharsets.UTF_8).trim();
    }

    // Very naive JSON helpers (for simple demo; not robust!)

    private static String getJsonString(String json, String key) {
        String pattern = "\"" + key + "\"";
        int idx = json.indexOf(pattern);
        if (idx < 0) return null;
        int colon = json.indexOf(":", idx);
        if (colon < 0) return null;
        int startQuote = json.indexOf("\"", colon + 1);
        if (startQuote < 0) return null;
        int endQuote = json.indexOf("\"", startQuote + 1);
        if (endQuote < 0) return null;
        return json.substring(startQuote + 1, endQuote);
    }

    private static Double getJsonDouble(String json, String key) {
        String num = getJsonNumber(json, key);
        if (num == null) return null;
        try {
            return Double.parseDouble(num);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Integer getJsonInt(String json, String key) {
        String num = getJsonNumber(json, key);
        if (num == null) return null;
        try {
            return Integer.parseInt(num);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String getJsonNumber(String json, String key) {
        String pattern = "\"" + key + "\"";
        int idx = json.indexOf(pattern);
        if (idx < 0) return null;
        int colon = json.indexOf(":", idx);
        if (colon < 0) return null;
        int start = colon + 1;
        while (start < json.length() && Character.isWhitespace(json.charAt(start))) start++;
        int end = start;
        while (end < json.length() && (Character.isDigit(json.charAt(end)) || json.charAt(end) == '.' || json.charAt(end) == '-')) {
            end++;
        }
        if (start == end) return null;
        return json.substring(start, end);
    }

    // Parse {"items":[{"productId":1,"quantity":2},...]} very naively
    private static List<Map<String, Integer>> parseItemsArray(String json) {
        int itemsIdx = json.indexOf("\"items\"");
        if (itemsIdx < 0) return null;
        int bracketStart = json.indexOf("[", itemsIdx);
        int bracketEnd = json.indexOf("]", bracketStart);
        if (bracketStart < 0 || bracketEnd < 0) return null;
        String arrayContent = json.substring(bracketStart + 1, bracketEnd).trim();
        if (arrayContent.isEmpty()) return Collections.emptyList();

        // Split objects by "},{" (naive; assumes no nested objects)
        String[] objects = arrayContent.split("\\},\\s*\\{");
        List<Map<String, Integer>> result = new ArrayList<>();
        for (String obj : objects) {
            String o = obj.trim();
            if (!o.startsWith("{")) o = "{" + o;
            if (!o.endsWith("}")) o = o + "}";
            Integer pid = getJsonInt(o, "productId");
            Integer qty = getJsonInt(o, "quantity");
            Map<String, Integer> map = new HashMap<>();
            if (pid != null) map.put("productId", pid);
            if (qty != null) map.put("quantity", qty);
            result.add(map);
        }
        return result;
    }

    private static String escape(String s) {
        return s.replace("\"", "\\\"");
    }
}

