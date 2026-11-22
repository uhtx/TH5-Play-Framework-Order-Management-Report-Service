# Bài thực hành 5 - Reporting Service

Dựa trên TH4 Play Framework Order Management.

## Service
- auth-service: 9000
- product-service: 9001
- order-service: 9002
- report-service: 9003

## Chức năng report-service
- Thống kê tồn kho
- Thống kê hàng đã bán
- Doanh thu
- Chi phí
- Lợi nhuận
- Báo cáo theo sản phẩm
- Báo cáo theo đơn hàng
- Đồng bộ dữ liệu từ product-service và order-service qua HTTP API
- Database riêng: report_service_db

## Cơ sở dữ liệu
1. Chạy schema.sql của auth-service, product-service và order-service như TH4.
2. Chạy report-service/conf/schema.sql.
3. Cập nhật db.password trong application.conf của 4 service nếu cần.

## Lưu ý về chi phí
BT5 yêu cầu chi phí/lợi nhuận nhưng TH4 ban đầu chỉ có giá bán. Project này bổ sung trường `cost_price` vào product-service. Chạy SQL sau trên product_service_db nếu database TH4 đã tồn tại:

ALTER TABLE products ADD COLUMN cost_price DECIMAL(10,2) NOT NULL DEFAULT 0.00;

Sau đó nhập giá vốn cho sản phẩm.

## Chạy
Mỗi service mở một terminal:

cd auth-service
sbt run

cd product-service
sbt run

cd order-service
sbt run

cd report-service
sbt run

## API report
GET  /health
GET  /reports/summary
GET  /reports/products
GET  /reports/orders
POST /reports/sync

Các API báo cáo yêu cầu Authorization: Bearer <JWT>.

## Cách kiểm tra
1. Đăng nhập qua auth-service để lấy JWT.
2. Dùng JWT tạo sản phẩm/đơn hàng theo TH4.
3. Đảm bảo có ít nhất một đơn `completed`.
4. Gọi POST /reports/sync.
5. Gọi GET /reports/summary, /reports/products, /reports/orders.
