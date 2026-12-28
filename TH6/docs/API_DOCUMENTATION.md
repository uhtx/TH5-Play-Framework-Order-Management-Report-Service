# Tài liệu API TH6

Tất cả API nghiệp vụ yêu cầu `Authorization: Bearer <JWT>`, trừ login và health.

| Method | Endpoint | Chức năng |
|---|---|---|
| POST | `/login` | Đăng nhập và nhận JWT |
| GET | `/products` | Danh sách sản phẩm |
| GET | `/products/:id` | Chi tiết sản phẩm |
| PUT | `/products/:id` | Cập nhật hoặc trừ/cộng tồn kho |
| POST | `/orders` | Tạo đơn và các chi tiết |
| PUT | `/orders/:id` | Cập nhật trạng thái |
| GET | `/order_items` | Danh sách chi tiết |
| POST | `/order_items` | Tạo chi tiết cho đơn đã có |
| POST | `/reports/orders` | Đồng bộ/tạo báo cáo đơn hàng |
| POST | `/reports/products` | Đồng bộ/tạo báo cáo sản phẩm |
| POST | `/reports/sync` | Đồng bộ cả báo cáo |
| GET | `/reports/orders` | Danh sách báo cáo đơn |
| GET | `/reports/orders/:id` | Báo cáo đơn theo ID |
| GET | `/reports/products` | Danh sách báo cáo sản phẩm |
| GET | `/reports/products/:id` | Báo cáo sản phẩm theo ID |

Trạng thái hợp lệ: `pending`, `completed`, `cancelled`.
