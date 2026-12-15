# Báo cáo test tải: 30.000 người dùng có làm hệ thống sập không?

- Ngày chạy: 15/12/2026, trên `main` tại `f12ffa2`
- Công cụ: **k6 v2.2.0** (Grafana k6), kịch bản mới [`load-tests/k6/surge-30k.js`](../../load-tests/k6/surge-30k.js)
- Nơi chạy: **laptop dev** (không phải production, không phải staging). Đây là lựa chọn có chủ đích: không bắn
  tải vào `concertth.site` đang phục vụ khách thật.
- Báo cáo trước đó (50 VU, 22/10/2026): [load-test-report.md](load-test-report.md). Kế hoạch: [load-test-plan.md](load-test-plan.md)

## 1. Kết luận

**Hệ thống không “chết”, nhưng ở mức 30.000 người dùng đồng thời thì với người dùng nó như đã sập.**

| Câu hỏi | Trả lời |
| --- | --- |
| Có service nào chết, hết bộ nhớ (OOM), phải khởi động lại không? | **Không.** Cả 4 service trả health `UP` suốt các lượt chạy; 0 `OutOfMemoryError`. |
| Có bán trùng, ghế kẹt, số liệu sai không? | **Không.** 19.575 lượt giữ ghế thành công, 0 ghế bị hai lượt giữ cùng lúc, 0 ghế `HELD` không có lượt giữ còn hiệu lực. |
| Chịu được bao nhiêu trên laptop? | Khoảng **250–280 request/giây** với tỉ lệ thao tác của một đợt mở bán, tương đương **khoảng 2.500–2.800 người dùng đồng thời**. Nếu chỉ duyệt catalog (không xem sơ đồ ghế, không giữ chỗ) thì khoảng **730 request/giây**. |
| Ở mức 30.000 người (≈ 3.000 request/giây) thì sao? | Hệ thống chỉ xử lý được khoảng 250 request/giây. **92% lượt truy cập không được phục vụ kịp**, p95 độ trễ **10 giây** (chạm ngưỡng timeout), **18% request lỗi do timeout**. Người dùng thấy trang quay mãi rồi báo lỗi. |
| Production (`t3.xlarge`) có chịu được 30.000 không? | **Không** (suy luận, chưa đo trên production). Máy production yếu hơn laptop thử nghiệm (4 vCPU burstable so với 6 nhân/12 luồng) và còn gánh thêm Ollama, Keycloak, 13 JVM và 4 app Next trên cùng một máy. Ước lượng trần là **vài nghìn người dùng đồng thời**, thấp hơn 30.000 khoảng một bậc độ lớn. |
| Nút cổ chai đầu tiên là gì? | **PostgreSQL (CPU)**: mọi request đọc đều truy vấn thẳng cơ sở dữ liệu, không có tầng cache. Sơ đồ ghế đọc lại toàn bộ 4.792 ghế mỗi lần. Postgres dùng tới **4–5 nhân CPU** trong khi các JVM còn dư. |

Muốn chịu được 30.000 người cần làm các việc ở mục 8: cache sơ đồ ghế và catalog, thêm phòng chờ ảo cho sự kiện
nóng, và tách Postgres khỏi máy chung.

## 2. Test bằng gì

| Thành phần | Vai trò |
| --- | --- |
| **k6 v2.2.0** | Bắn tải HTTP và đo độ trễ (p50/p95/p99), tỉ lệ lỗi, số lượt bị bỏ. Đây cũng là công cụ của bộ `load-tests/` có sẵn trong dự án. |
| `load-tests/k6/surge-30k.js` (mới) | Kịch bản “mở bán” tăng tải theo bậc (xem mục 3). |
| Keycloak cục bộ | 300 tài khoản thử `loadtest-NNNN@loadtest.local` (vai `CUSTOMER`). Token lấy bằng password grant qua client `web-customer`, mỗi người một token. Tệp token không commit. |
| PowerShell + `docker stats` | Ghi CPU/RAM của máy, từng JVM, k6 và từng container mỗi ~6 giây trong lúc chạy. |
| `psql` | Kiểm bất biến sau tải: ghế giữ trùng, ghế kẹt, lượt giữ chưa hết hạn. |

**Vì sao không tạo 30.000 người dùng ảo (VU) thật:** mỗi VU của k6 tốn vài MB RAM, nên 30.000 VU cần hàng chục GB.
Máy chạy k6 sẽ hết RAM trước khi hệ thống kịp chịu tải. Kịch bản vì vậy dùng **mô hình mở (`constant-arrival-rate`)**:
k6 bắn đúng N request mỗi giây dù hệ thống nhanh hay chậm, giống khách thật vẫn tiếp tục kéo vào khi trang đã chậm.

**Quy đổi 30.000 người dùng ra request/giây:** một người đang chọn ghế thao tác khoảng **10 giây một lần** (xem sơ đồ,
bấm ghế, đọc giá). Vậy 30.000 người đồng thời ≈ **3.000 request/giây**, và đó là bậc cuối của bài test. Theo cùng
giả định, N request/giây ≈ 10 × N người dùng đồng thời.

## 3. Kịch bản

Mỗi lượt là **một thao tác** của một người ngẫu nhiên trong 30.000 người:

| Thao tác | Tỉ lệ | Endpoint |
| --- | ---: | --- |
| Xem sơ đồ ghế (có `Accept-Encoding: gzip`, như trình duyệt) | 35% | `GET /v1/sessions/{id}/seats` |
| Danh sách / tìm kiếm sự kiện | 20% | `GET /v1/events?size=20&query=…` |
| Chi tiết sự kiện | 15% | `GET /v1/events/bigbang-my-dinh` |
| Giữ 1 ghế ngẫu nhiên, thành công thì nhả ngay | 30% | `POST /v1/sessions/{id}/holds` → `DELETE /v1/holds/{id}` |

- Suất mục tiêu: **BIGBANG World Tour (Mỹ Đình), 4.792 ghế**, đang mở bán. Sơ đồ ghế: 798 KB JSON, 94 KB sau gzip.
- Bậc tải: **50 → 100 → 200 → 400 → 800 → 1.500 → 3.000 request/giây**, mỗi bậc 75 giây, nghỉ 25 giây giữa hai bậc.
  Mỗi bậc được thống kê riêng.
- Tối đa 1.200 VU k6. Bậc nào cần nhiều hơn (vì request treo lâu) thì k6 **bỏ lượt** và đếm vào `dropped_iterations`:
  đó là số khách không được phục vụ.
- Timeout mỗi request 10 giây. Quá thời gian đó coi như người dùng bỏ đi và tính là lỗi.
- Mỗi khách ẩn danh mang một `X-Forwarded-For` riêng (`10.x.y.z`). Gateway tin một tầng proxy (`trusted-proxy-count=1`),
  đúng như sau nginx ở production, nên rate limit 50 request/giây/IP áp theo từng người như ngoài đời.
  Khách đã đăng nhập bị giới hạn theo tài khoản (giữ chỗ: 5 request/giây/người); 300 tài khoản cho 30% lượt giữ chỗ
  nên mỗi người dưới 3 request/giây, không chạm trần này.
- Định nghĩa: **thành công** = 2xx/3xx, hoặc 409 khi giữ ghế (ghế đã có người giữ: câu trả lời đúng).
  **Lỗi máy chủ** = 5xx hoặc timeout. **429** đếm riêng: hệ thống tự vệ, không phải sập.

## 4. Môi trường

| | |
| --- | --- |
| Máy | Laptop i5-11400H (6 nhân / 12 luồng), RAM 15,9 GB, Windows 11; Docker Desktop (VM 12 CPU, 5,8 GB) |
| Hạ tầng (Docker, `deploy/compose/infra.yml`) | PostgreSQL 16, Redis 7, RabbitMQ, Keycloak 26 (dev) |
| Service (jar build từ `main`, 1 JVM mỗi service) | api-gateway (`-Xmx384m`), identity-service (384m), catalog-service (384m), inventory-service (768m); pool DB mặc định 10 kết nối/service |
| Không bật | ordering, payment, ticketing, ledger, notification, realtime, AI, frontend Next. **Luồng đặt đơn và thanh toán không được đo ở đây.** |
| Dùng chung | k6, cả hệ thống và các ứng dụng khác của máy cùng tranh **một CPU**. CPU tổng của máy chạm 100% ở mọi bậc từ 200 request/giây. |
| Cấu hình | Không nạp `.env` (không có khoá thật nào trong tiến trình), rate limit mặc định (50/100, giữ chỗ 5/10) |

## 5. Kết quả

### 5.1 Lượt chính: tỉ lệ thao tác mở bán, 50 → 3.000 request/giây

| Bậc (mục tiêu rps) | rps thực | Lượt bị bỏ | p50 | p95 | p99 | 5xx / timeout | p95 sơ đồ ghế | p95 giữ ghế | p95 danh sách | p95 chi tiết |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 50 | 65 | 0 | 28 ms | 140 ms | 513 ms | 0% | 148 ms | 278 ms | 63 ms | 47 ms |
| 100 | 130 | 0 | 18 ms | 69 ms | 130 ms | 0% | 89 ms | 69 ms | 32 ms | 19 ms |
| **200** | 224 | **11%** | **4,6 s** | **8,2 s** | 9,4 s | 0,46% | 8,0 s | 9,1 s | 107 ms | 79 ms |
| 400 | 282 | 43% | 5,6 s | 7,6 s | 8,4 s | 0,03% | 7,4 s | 8,3 s | 64 ms | 45 ms |
| 800 | 275 | 72% | 6,0 s | 7,8 s | 8,6 s | 0,06% | 7,6 s | 8,5 s | 92 ms | 68 ms |
| 1.500 | 251 | 86% | 6,2 s | 10,0 s | 10,0 s | **9,9%** | 10,0 s | 10,0 s | 852 ms | 762 ms |
| **3.000 (≈ 30k người)** | **256** | **92%** | 6,4 s | **10,0 s** | 10,0 s | **18,1%** | 10,0 s | 10,0 s | 1,0 s | 935 ms |

“rps thực” tính cả request nhả ghế (mỗi lượt giữ thành công sinh thêm một `DELETE`), nên ở bậc thấp cao hơn mục tiêu.

Đọc kết quả:

1. **Tới 100 request/giây (~1.000 người) mọi thứ nhanh**: p95 dưới 150 ms ở mọi endpoint, 0 lỗi.
2. **Từ 200 request/giây (~2.000 người) hệ thống bão hoà**: thông lượng dừng ở **250–280 request/giây** dù tải
   tăng gấp 15 lần sau đó. Request xếp hàng, p50 nhảy từ 18 ms lên 4,6 s, và 1.200 VU của k6 bị chiếm hết.
3. **Phần chậm là inventory** (sơ đồ ghế, giữ ghế). Danh sách và chi tiết sự kiện (catalog) vẫn dưới 110 ms tới bậc 800,
   vì phần lớn khách đang kẹt chờ inventory chứ không tới catalog.
4. **Từ 1.500 request/giây bắt đầu lỗi thật**: 10–18% request quá 10 giây; catalog cũng bị kéo chậm theo (p95 ~1 s)
   vì cả máy đã hết CPU.
5. **Không có khoảnh khắc “sập hẳn”**: hệ thống vẫn trả lời khoảng 250 request/giây suốt bậc 3.000 và hồi phục ngay sau
   khi tải dừng, health luôn `UP`. Hỏng ở đây là **quá tải kéo dài**: khách vào sau phải chờ, phần lớn hết thời gian.

### 5.2 Lượt tách riêng: chỉ catalog (50% danh sách, 50% chi tiết)

| Bậc | rps thực | Lượt bị bỏ | p50 | p95 | p99 | Lỗi |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 300 | 300 | 0 | 7 ms | 15 ms | 25 ms | 0% |
| 600 | 600 | 0 | 11 ms | 94 ms | 486 ms | 0% |
| 1.200 | **709** | 41% | 1,7 s | 2,3 s | 2,7 s | 0% |
| 2.400 | **730** | 70% | 1,6 s | 2,3 s | 2,8 s | 0% |

Catalog chịu khoảng **700 request/giây** rồi bão hoà, không có lỗi nào. Trong lúc đó JVM catalog chỉ dùng ~1,7 nhân
và gateway ~2,5 nhân, còn **Postgres dùng 4,1–4,7 nhân**: Postgres là giới hạn ngay cả với các trang đọc nhẹ nhất.

### 5.3 Nhiều người chung một IP (NAT nhà mạng, wifi sân vận động)

200 request/giây từ **cùng một IP**, chỉ đọc catalog, 30 giây: **4.400/6.000 request (73%) bị trả 429**. Hệ thống
phục vụ đúng 50 request/giây cho IP đó như cấu hình. Rate limit hoạt động đúng thiết kế, nhưng nghĩa là **cả nghìn người
chung một wifi sự kiện chỉ được chia nhau 50 request/giây** (mục 8).

### 5.4 Tính đúng đắn sau tải

| Kiểm | Kết quả |
| --- | --- |
| Giữ ghế: 201 / 409 / 4xx khác | 19.575 / 5.483 / 0 |
| Ghế nằm trong ≥ 2 lượt giữ còn hiệu lực | **0** |
| Ghế `HELD` mà không có lượt giữ còn hiệu lực | **0** |
| Lượt giữ còn treo sau test | 1.131: request giữ đã chạy xong ở server nhưng k6 đã bỏ chờ (timeout 10 s) nên không gửi lệnh nhả. Giống khách đóng tab. **Đã kiểm lại ~10 phút sau: tất cả đã `EXPIRED`, mọi ghế về `AVAILABLE`, không còn ghế `HELD`.** |
| 429 trong lượt chính | 3 (rate limit không làm méo phép đo) |
| `OutOfMemoryError` / service khởi động lại | 0 / 0 |

### 5.5 Tài nguyên (đỉnh trong lượt chính)

| Thành phần | CPU đỉnh (% của cả máy 12 luồng) | RAM đỉnh |
| --- | ---: | ---: |
| **PostgreSQL** | **~45% (5,4 nhân)** | 240 MB |
| inventory-service | 26% (~3 nhân) | 558 MB |
| api-gateway | 19% | 655 MB |
| catalog-service | 10% | 311 MB |
| identity-service | 2% | 263 MB |
| Redis | ~2,5% | 10 MB |
| k6 | 35% | 1,3 GB |
| **CPU tổng của máy** | **100%** từ bậc 200 | RAM trống thấp nhất ~1 GB |

## 6. Điểm nghẽn

1. **Mọi request đọc đều xuống PostgreSQL, không có cache.**
   - Sơ đồ ghế: mỗi request không có `If-None-Match` khớp đọc lại **toàn bộ 4.792 dòng** `session_seats` và tuần tự hoá
     ~800 KB JSON. Lúc mở bán, mỗi lượt giữ ghế làm `availabilityVersion` nhảy, nên ETag gần như không bao giờ trúng:
     304 sớm (đã sửa ở báo cáo trước) không cứu được đúng lúc cần nhất. Với suất 16.796 ghế (chung kết VBA), mỗi lần đọc
     nặng gấp 3,5 lần.
   - Catalog: trang danh sách chạy truy vấn có subquery tương quan cho từng sự kiện, kèm truy vấn danh sách thành phố;
     chi tiết sự kiện chạy thêm 2–3 truy vấn. Mỗi truy vấn rẻ nhưng không được cache, nên 700 request/giây đã đủ chiếm
     hết 4–5 nhân của Postgres.
2. **Giữ ghế là một giao dịch nhiều câu lệnh** (kiểm cửa bán, kiểm ghế trống, đếm hạn mức mua của người dùng, ghi hold,
   ghi idempotency, outbox). Nó dùng chung Postgres với các luồng đọc ở trên nên chậm theo: p95 giữ ghế từ 69 ms lên 8–10 s.
3. **Không có cơ chế từ chối sớm khi quá tải.** Request xếp hàng trong Tomcat và pool DB tới khi khách bỏ đi (10 s) thay vì
   nhận ngay `503 Retry-After`. Server vẫn làm hết phần việc của request đã bị bỏ, kể cả giữ ghế giùm người đã đi
   (1.131 lượt giữ treo ở mục 5.4).
4. **Nhiễu log khi quá tải:** inventory ghi **2.139 dòng `ERROR … Lỗi không lường trước`** và gateway 4.383 dòng `ERROR`.
   Tất cả là `AsyncRequestNotUsableException` / “response already committed” khi client đã ngắt kết nối. Đó không phải
   lỗi của server, nhưng che mất lỗi thật đúng lúc sự cố.

Vì k6 và toàn bộ hệ thống dùng chung một CPU, con số 250–280 request/giây là **trần của laptop này**, không phải trần
tuyệt đối của mã nguồn. Thứ tự các điểm nghẽn thì không đổi khi lên máy mạnh hơn: Postgres sẽ vẫn bão hoà trước.

## 7. Suy ra cho production

Production (`deploy/compose/prod.yml`, `deploy/scripts/aws-bootstrap.sh`) là **một EC2 `t3.xlarge`: 4 vCPU burstable,
16 GB RAM**. Trên đó chạy cùng lúc 13 JVM (768 MB mỗi cái), Ollama (8 GB), 4 app Next, Postgres, Redis, RabbitMQ,
Keycloak và nginx.

- 4 vCPU của `t3` chỉ được chạy hết công suất khi còn CPU credit. Hết credit thì mỗi vCPU tụt về **40%**. Đợt mở bán kéo
  dài là đúng loại tải làm cạn credit.
- Laptop thử nghiệm có 6 nhân/12 luồng và chỉ chạy 4 service. Production có ít CPU hơn mà gánh nhiều tiến trình hơn,
  nên **trần thực tế của production thấp hơn 250–280 request/giây đo được ở đây**. Ước lượng: **một vài nghìn người
  dùng đồng thời** (cùng giả định 10 giây/thao tác).
- **30.000 người cùng vào một đợt mở bán sẽ làm production quá tải**: phần lớn khách chờ rồi nhận lỗi timeout.
  Theo những gì đo được ở đây, dữ liệu sẽ không sai và không bán trùng, nhưng trải nghiệm là sập.

Đây là **suy luận** từ số đo trên laptop và cấu hình production, **không phải số đo production**. Muốn có số cho cổng
Milestone 03 thì phải chạy lại trên staging cùng cấu hình (mục 9).

## 8. Khuyến nghị (theo thứ tự lợi ích / công sức)

1. **Cache sơ đồ ghế theo (suất, `availabilityVersion`)** trong bộ nhớ hoặc Redis, kèm bản đã nén sẵn: mọi khách ẩn danh
   cùng version nhận chung một bản, không đọc lại hàng nghìn dòng mỗi request. Tốt hơn nữa: gửi sơ đồ tĩnh (vị trí,
   hạng vé) một lần qua CDN, rồi chỉ gửi **trạng thái ghế dạng gọn** (bitmap hoặc danh sách ghế đã giữ/bán), hoặc đẩy
   thay đổi qua realtime-gateway thay vì cho khách hỏi lại liên tục.
2. **Cache catalog công khai** (danh sách, chi tiết, danh sách thành phố) với TTL 5–30 giây, trong service hoặc bằng
   micro-cache của nginx. Dữ liệu này hầu như không đổi trong lúc mở bán.
3. **Phòng chờ ảo cho sự kiện nóng**: cho vào trang chọn ghế theo nhịp mà hệ thống chịu được (ví dụ vài trăm người mỗi
   phút), những người còn lại xếp hàng có số thứ tự. Đây là cách các hệ thống bán vé lớn xử lý đỉnh 30.000+ người:
   không cố phục vụ tất cả cùng lúc.
4. **Từ chối sớm khi quá tải**: đặt timeout ngắn ở gateway, giới hạn hàng đợi (pool DB, Tomcat) và trả `503` kèm
   `Retry-After` thay vì để khách chờ 10 giây. Nếu khách đã ngắt kết nối thì huỷ luôn phần việc giữ ghế.
5. **Tách hạ tầng production**: Postgres sang máy riêng hoặc RDS; đưa Ollama ra khỏi máy chính; dùng instance không
   burstable (`c6i`/`m6i`) và chạy 2+ bản của gateway và inventory.
6. **Xem lại rate limit theo IP cho khách ẩn danh** (50 request/giây/IP). Một wifi sân vận động hay NAT nhà mạng có thể
   chứa hàng nghìn người. Khi đọc catalog và sơ đồ ghế đã có cache thì có thể nới trần cho đường đọc, hoặc khoá theo
   cookie/thiết bị thay vì IP.
7. **Hạ mức log** của `AsyncRequestNotUsableException` (client ngắt kết nối) từ `ERROR` xuống `DEBUG` ở
   `GlobalExceptionHandler`, để log lúc sự cố chỉ còn lỗi thật.
8. **Chạy lại trên staging cùng cấu hình production**, đặt k6 trên một máy khác (hoặc k6 phân tán) để công cụ không
   tranh CPU với hệ thống, và có bật ordering/payment (payOS giả) để đo cả luồng đặt đơn.

## 9. Giới hạn của phép thử

- **Laptop dùng chung, không phải production**: k6 và hệ thống tranh nhau một CPU; các con số là trần của máy này.
- **Chỉ 4 service**: không đo đặt đơn, thanh toán, phát vé, thông báo, realtime. Những luồng đó chỉ thêm tải vào
  cùng Postgres, nên trần thật còn thấp hơn.
- **Giả định 10 giây/thao tác** để quy đổi người dùng ra request/giây. Khách thật lúc mở bán thường bấm F5 liên tục, tức
  nhiều hơn 1 request/10 giây, nên 30.000 người thật có thể tạo **hơn** 3.000 request/giây.
- **Chưa mô phỏng tải trang web** (HTML, JS, ảnh của Next/nginx) và **chưa mô phỏng đăng nhập hàng loạt** vào Keycloak:
  300 token được cấp trước khi chạy.
- **Một suất 4.792 ghế.** Suất 16.796 ghế (dữ liệu demo đã đóng bán) sẽ nặng hơn nhiều ở phần sơ đồ ghế.
- Dữ liệu sinh ra trong DB dev: khoảng 21.000 bản ghi `seat_holds` (đã nhả hoặc hết hạn), bản ghi idempotency, và 300 tài
  khoản thử trong Keycloak cục bộ.

## 10. Chạy lại

```bash
# 1. Hạ tầng + 4 service (jar), KHÔNG nạp .env
docker compose -f deploy/compose/infra.yml up -d postgres redis rabbitmq keycloak
./scripts/apply-rabbitmq-topology.sh
#    mỗi service: MANAGEMENT_PORT=<cổng+1000> OIDC_ISSUER=KEYCLOAK_ISSUER=http://localhost:8081/realms/nexaticket \
#                 java -Xmx384m -jar backend/services/<svc>/target/<svc>-0.1.0-SNAPSHOT.jar   (inventory: -Xmx768m)

# 2. Tạo người dùng thử trong Keycloak cục bộ, cấp token (mỗi dòng một token) vào tokens.txt — KHÔNG commit
#    (token sống 900 s: cấp lại ngay trước mỗi lượt; lượt chính dài ~12 phút)

# 3. Lượt chính (đường dẫn TOKENS_FILE phải tuyệt đối)
k6 run -e TOKENS_FILE=$PWD/tokens.txt -e SESSION_ID=<suất đang mở bán> -e EVENT_SLUG=<slug> \
       -e STEP_DUR=75s load-tests/k6/surge-30k.js

# 4. Chỉ catalog / chung một IP
k6 run ... -e MIX=list:50,detail:50 -e STEPS=300,600,1200,2400 -e STEP_DUR=45s load-tests/k6/surge-30k.js
k6 run ... -e MIX=list:50,detail:50 -e SAME_IP=1 -e STEPS=200 -e STEP_DUR=30s load-tests/k6/surge-30k.js
```

Biến của `surge-30k.js`: `STEPS` (danh sách request/giây), `STEP_DUR`, `MIX` (`seat|list|detail|hold`), `USERS`
(mặc định 30.000), `MAX_VUS` (1.200), `REQ_TIMEOUT` (10s), `SAME_IP=1`, `SUMMARY_FILE`. Tóm tắt JSON có số đo riêng
cho từng bậc (`http_req_duration{step:r800}`, `dropped_iterations{scenario:r800}`…).
`lib/common.js` từ chối mọi host không phải localhost/staging/test, nên script không thể vô tình bắn vào production.
