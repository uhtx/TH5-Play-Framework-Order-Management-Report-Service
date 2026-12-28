# Kiến trúc hệ thống TH6

Hệ thống gồm Auth Service (9000), Product Service (9001), Order Service (9002) và Report Service (9003). Mỗi service dùng MySQL riêng:

- `auth_service_db`
- `product_service_db`
- `order_service_db`
- `report_service_db`

Luồng mua hàng:

1. Client đăng nhập để nhận JWT.
2. Product Service trả danh sách và thông tin tồn kho.
3. Order Service kiểm tra sản phẩm qua HTTP và tạo đơn cùng `order_items`.
4. Order Service trừ tồn kho qua HTTP; nếu trừ thất bại thì rollback đơn và hoàn tác các lần trừ đã thành công.
5. Order chuyển sang `completed` sau giả định thanh toán/vận chuyển hoàn tất.
6. Report Service đồng bộ dữ liệu từ Product và Order, chỉ cộng các mục thuộc đơn `completed`.
