# TH5 - Reporting Service

Project này là bài thực hành 5 phát triển dựa trên bài thực hành 4.

## Cấu trúc
- auth-service: cổng 9000
- product-service: cổng 9001
- order-service: cổng 9002
- report-service: cổng 9003

Report Service có database riêng `report_service_db` và cung cấp báo cáo:
- hàng tồn
- hàng bán được
- doanh thu
- chi phí
- lợi nhuận
- theo sản phẩm
- theo đơn hàng

## Cấu hình
Các file `*/conf/application.conf` đang dùng `db.password = "CHANGE_ME"`. Đổi thành mật khẩu MySQL trên máy trước khi chạy.

## Database
Chạy các file `schema.sql` trong từng service. Với Product Service, nếu database TH4 đã tồn tại, có thể chạy `conf/migration_bt5.sql` để thêm `cost_price`.

## Chạy
Khởi động 4 service lần lượt trên các cổng 9000, 9001, 9002, 9003.
