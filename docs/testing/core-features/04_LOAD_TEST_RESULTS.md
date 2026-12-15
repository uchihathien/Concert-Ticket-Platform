# 04 — Kết quả kiểm thử tải (local)

## Điều kiện đo

- **Phần cứng:** 1 MacBook. Toàn bộ 13 service, PostgreSQL, Redis, RabbitMQ, Keycloak, các web dev server và Expo chạy **chung máy**.
- **Cấu hình:** Hikari pool của inventory là 10 kết nối (`DB_POOL_SIZE` mặc định).
- **Công cụ:** k6 **chưa cài** trên máy. Repo có sẵn các kịch bản k6 trong `load-tests/k6/*.js`, nhưng không cài thêm công cụ trong đợt audit. Thay vào đó dùng:
  - Node 26 (`fetch` của undici, `Promise.all`) cho môi trường local đang chạy: `scripts/live-core.mjs`;
  - JUnit + Testcontainers cho môi trường cô lập: `scripts/CoreFeaturesAuditIT.java`.
- **Cách phân loại response:**
  - 409 `SEAT_UNAVAILABLE`, `ZONE_SOLD_OUT`, `CUSTOMER_LIMIT_EXCEEDED`, `REQUEST_IN_PROGRESS` và 429 rate limit là **từ chối đúng nghiệp vụ**, không tính là lỗi.
  - 5xx, lỗi mạng và timeout (15 s) là **lỗi hệ thống**.

## A. Mọi người tranh chấp **cùng một ghế**

### A1. Live, gọi thẳng inventory (đo đúng logic khoá, bỏ qua rate limit của gateway)

| Mức đồng thời | Tổng request | Thành công | Từ chối nghiệp vụ | Lỗi hệ thống | Timeout | avg (ms) | p95 | p99 | max | Throughput (req/s) | Bán trùng | Bán vượt |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 2 | 10 | 5 | 5 | 0 | 0 | 85,9 | 353,8 | 353,8 | 353,8 | 22,5 | 0 | 0 |
| 10 | 50 | 5 | 45 | 0 | 0 | 18,4 | 42,5 | 44,3 | 44,3 | 439,7 | 0 | 0 |
| 50 | 250 | 5 | 245 | 0 | 0 | 50,2 | 94,2 | 100,6 | 102,1 | 820,4 | 0 | 0 |
| 100 | 500 | 5 | 495 | 0 | 0 | 121,4 | 238,4 | 240,5 | 241,8 | 686,3 | 0 | 0 |
| 200 | 1000 | 5 | 995 | 0 | 0 | 446,7 | 2182,5 | 2212,4 | 2217,7 | 342,3 | 0 | 0 |

Ghi chú:
- Mức 2 có p95 cao (354 ms) vì vòng đầu tiên gặp JIT và kết nối lạnh. Mẫu chỉ có 10 request.
- Ở mức 200, p95 tăng lên 2,2 s. Nguyên nhân là pool DB chỉ 10 kết nối, nên request xếp hàng chờ connection. **Không có lỗi hoặc timeout.**

### A2. Live, qua api-gateway

| Mức | Tổng | Thành công | Từ chối nghiệp vụ | Lỗi hệ thống | avg | p95 | p99 | Throughput |
|---|---|---|---|---|---|---|---|---|
| 2 | 6 | 3 | 3 × 409 | 0 | 34,2 | 62,6 | 62,6 | 55,5 |
| 10 | 30 | 3 | 23 × 409 + 4 × 429 | 0 | 17,8 | 27,5 | 27,7 | 429,6 |

Với 4 tài khoản và giới hạn 5 rps/người, gateway trả 429 trước khi request tới inventory. Lần audit trước cho kết quả tương tự: ở mức 50 và 100 qua gateway, phần lớn request nhận 429.

### A3. ENV-IT (cô lập, user khác nhau cho mỗi request, 10 vòng)

| Mức | Tổng | Thành công | Từ chối nghiệp vụ | Lỗi hệ thống | avg | p95 | p99 | max | Bán trùng |
|---|---|---|---|---|---|---|---|---|---|
| 2 | 20 | 10 | 10 | 0 | 2 | 4 | 5 | 5 | 0 |
| 10 | 100 | 10 | 90 | 0 | 3 | 5 | 6 | 7 | 0 |
| 50 | 500 | 10 | 490 | 0 | 10 | 20 | 32 | 33 | 0 |
| 100 | 1000 | 10 | 990 | 0 | 18 | 33 | 35 | 38 | 0 |
| 200 | 2000 | 10 | 1990 | 0 | 33 | 66 | 87 | 94 | 0 |

ENV-IT đo thời gian gọi handler trong cùng JVM, không qua HTTP.

## B. Nhiều người đặt **nhiều ghế khác nhau**

| Môi trường | Request đồng thời | Vòng | Thành công | Lỗi hệ thống | avg (ms) | p95 | p99 | Throughput (req/s) | Bất biến DB/Redis |
|---|---|---|---|---|---|---|---|---|---|
| Live (inventory) | 80 (4 user × 20 ghế) | 3 | 240/240 | 0 | 89,6–109,1 | 104,5–120,7 | 106,9–125,2 | 632–741 | Đúng cả 3 vòng |
| IT | 200 (200 user × 200 ghế) | 1 | 200/200 | 0 | — | — | — | khoảng 700–790 (tổng 254–281 ms) | Đúng |

## Trạng thái cuối

| Suất | held | reserved | sold | holders | hold item ACTIVE | khoá Redis | Đánh giá |
|---|---|---|---|---|---|---|---|
| QA 0001 | 0 | 0 | 0 | 0 | 0 | 0 | ok |
| QA 0002 | 0 | 0 | 0 | 0 | 0 | 0 | ok |

Mọi giữ chỗ test đã được nhả qua API.

## Kết luận về tải

| Mức tải | Kết luận |
|---|---|
| ≤ 200 request đồng thời trên 1 ghế, và 80–200 request trên ghế khác nhau | **Đã kiểm thử thành công** trên local: 0 bán trùng, 0 lỗi hệ thống. |
| 10.000 người dùng đồng thời (NFR-06) | **Chưa kiểm thử, NOT VERIFIED.** Không được kết luận hệ thống chịu được mức này. |
| Throughput ổn định | Không đo. Chỉ đo theo đợt (burst), chưa có kịch bản tải kéo dài nhiều phút. |
| Tài khoản thật sự độc lập trên live | Chỉ có 4 tài khoản, vì không có quyền admin Keycloak để tạo thêm. Mức "100 người" trên live thực chất là 100 request từ 4 tài khoản. ENV-IT bù cho điểm này bằng 2–200 user ID khác nhau. |
