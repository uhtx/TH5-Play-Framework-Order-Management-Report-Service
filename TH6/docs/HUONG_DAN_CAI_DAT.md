# Hướng dẫn cài đặt

Yêu cầu: JDK 21, sbt 1.10.7, MySQL 8+.

1. Chạy lần lượt các file `conf/schema.sql` của Auth, Product, Order và Report.
2. Nếu database Product TH4 đã tồn tại, chạy `product-service/conf/migration_bt5.sql`.
3. Thiết lập biến môi trường `DB_PASSWORD` cho MySQL.
4. Không commit mật khẩu thật hoặc JWT secret thật.
5. Khởi động từng terminal:

```bat
cd auth-service
sbt run
```

```bat
cd product-service
sbt run
```

```bat
cd order-service
sbt run
```

```bat
cd report-service
sbt run
```
