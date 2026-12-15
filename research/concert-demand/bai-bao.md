# Dự báo tổng cầu vé concert trước thời điểm mở bán bằng học máy trên đặc trưng công khai

**Tác giả:** Lữ Đình Thiện — Khoa Công nghệ Thông tin
*Bản nháp — tháng 10/2026*

## Tóm tắt (Abstract)

Quyết định quan trọng nhất của ban tổ chức concert — chọn địa điểm, định giá, phân bổ hạng vé — phải được đưa ra *trước khi mở bán*, khi chưa có bất kỳ dữ liệu giao dịch nào. Bài báo này nghiên cứu bài toán dự báo tổng cầu vé concert tại thời điểm trước mở bán, chỉ sử dụng các đặc trưng công khai: độ nổi tiếng của nghệ sĩ (số người nghe Spotify, Google Trends), thuộc tính sự kiện (địa điểm, sức chứa, giá vé) và bối cảnh (ngày diễn, mức độ cạnh tranh). Chúng tôi mô hình hóa bài toán theo hai đầu ra: hồi quy *tỷ lệ lấp đầy* (số vé bán / sức chứa) và phân lớp *xác suất cháy vé* (sold-out). Trên bộ dữ liệu 800 sự kiện được mô phỏng có kiểm soát từ các quy luật cầu đã công bố trong văn liệu, LightGBM đạt MAE 0,162 ± 0,001 và R² 0,66 cho bài hồi quy, AUC 0,939 ± 0,003 và F1 0,81 cho bài phân lớp, vượt rõ rệt các baseline tuyến tính và Random Forest. Phân tích SHAP và thí nghiệm ablation cho thấy nhóm đặc trưng độ nổi tiếng/mức độ quan tâm trực tuyến là yếu tố quyết định: loại bỏ nhóm này khiến AUC giảm từ 0,939 xuống 0,556 — gần mức ngẫu nhiên. Mô hình vẫn tổng quát hóa được sang nghệ sĩ chưa từng xuất hiện trong tập huấn luyện (AUC 0,908). Kết quả được tích hợp thành dịch vụ dự báo trong nền tảng bán vé NexaTicket.

**Từ khóa:** dự báo cầu, vé sự kiện, học máy, gradient boosting, SHAP, cold-start

## 1. Giới thiệu

Thị trường biểu diễn trực tiếp tại Việt Nam tăng trưởng nhanh sau đại dịch, nhưng ban tổ chức vẫn ra các quyết định nhiều rủi ro nhất — thuê địa điểm, chốt khung giá, chia hạng vé — chủ yếu bằng kinh nghiệm. Chọn địa điểm quá lớn dẫn đến lỗ vận hành và hình ảnh "ế vé"; chọn quá nhỏ bỏ lỡ doanh thu và đẩy khán giả sang chợ đen. Khác với dự báo doanh số bán lẻ vốn có chuỗi lịch sử dài, mỗi concert là một "sản phẩm mới" chỉ bán một lần: tại thời điểm cần dự báo, *không tồn tại dữ liệu giao dịch nào của chính sự kiện đó*. Đây là bài toán dự báo cầu trong điều kiện khởi đầu lạnh (cold-start demand forecasting).

Bài báo đặt ba câu hỏi nghiên cứu:

- **RQ1.** Có thể dự báo tổng cầu vé concert trước mở bán chỉ từ đặc trưng công khai với độ chính xác bao nhiêu, so với các baseline đơn giản?
- **RQ2.** Nhóm đặc trưng nào đóng góp nhiều nhất — độ nổi tiếng của nghệ sĩ, giá vé, hay bối cảnh sự kiện?
- **RQ3.** Mô hình có tổng quát hóa sang nghệ sĩ chưa từng xuất hiện trong tập huấn luyện hay không?

**Đóng góp** của bài báo gồm: (1) một khung bài toán hai đầu ra cho dự báo cầu pre-sale — hồi quy tỷ lệ lấp đầy và phân lớp sold-out — cùng quy trình đánh giá chống rò rỉ thời gian; (2) bộ sinh dữ liệu mô phỏng có kiểm soát dựa trên các quy luật cầu đã công bố, dùng được làm benchmark khi dữ liệu thương mại không sẵn có; (3) đánh giá thực nghiệm có hệ thống bốn họ mô hình kèm phân tích SHAP và ablation định lượng vai trò của tín hiệu quan tâm trực tuyến; (4) hiện thực hóa thành dịch vụ dự báo tích hợp vào nền tảng bán vé microservice NexaTicket.

## 2. Nghiên cứu liên quan

**Dự báo từ tín hiệu trực tuyến.** Asur và Huberman [1] chứng minh lượng thảo luận trên Twitter dự báo được doanh thu phòng vé tốt hơn các chỉ báo thị trường truyền thống; Choi và Varian [2] dùng Google Trends "dự báo hiện tại" cho nhiều chuỗi kinh tế. Các kết quả này gợi ý mức độ quan tâm trực tuyến là proxy khả dụng cho cầu chưa quan sát được — giả thuyết mà chúng tôi kiểm định trong RQ2 cho miền concert.

**Dự báo cầu sự kiện.** Các nghiên cứu dự báo khán giả thể thao sử dụng đặc trưng đội bóng, lịch thi đấu và thời tiết với mô hình cây quyết định; nghiên cứu về thị trường vé thứ cấp (StubHub/SeatGeek) tập trung vào động học giá sau mở bán. Điểm khác biệt của chúng tôi là dự báo tại thời điểm *trước* mở bán, khi chuỗi giao dịch chưa tồn tại.

**Mô hình cho dữ liệu bảng.** Gradient boosting (XGBoost [3], LightGBM [4]) nhiều năm liền thống trị các bài toán dữ liệu bảng; Grinsztajn và cộng sự [5] chỉ ra một cách hệ thống rằng mô hình cây vẫn vượt mạng nơ-ron sâu trên dữ liệu bảng cỡ nhỏ và vừa — đúng chế độ dữ liệu của bài toán này. Để giải thích mô hình, chúng tôi dùng SHAP [6], khung quy kết đóng góp đặc trưng dựa trên giá trị Shapley.

## 3. Dữ liệu

### 3.1. Bối cảnh và phương án mô phỏng

Dữ liệu giao dịch vé tại Việt Nam là tài sản thương mại không công bố; các nền tảng chỉ hiển thị trạng thái còn/hết vé theo thời gian thực, đòi hỏi thu thập tích lũy nhiều tháng. Trong phạm vi nghiên cứu này, chúng tôi xây dựng **bộ sinh dữ liệu mô phỏng có kiểm soát** gồm 800 sự kiện (2022–2025), trong đó cầu tiềm ẩn được sinh từ mô hình log-tuyến tính phản ánh các quy luật đã công bố: cầu co giãn âm theo giá tương đối, tăng theo độ nổi tiếng nghệ sĩ (phân phối log-normal của số người nghe hằng tháng), hiệu ứng cuối tuần/dịp lễ, và suy giảm theo mức độ cạnh tranh cùng kỳ, cộng nhiễu không quan sát được (σ = 0,55 trên thang log). Nhãn được kiểm duyệt tự nhiên: với sự kiện cháy vé, chỉ quan sát được cầu ≥ sức chứa.

### 3.2. Đặc trưng

Mỗi sự kiện là một dòng với 16 đặc trưng, **tất cả đều là giá trị biết được tại thời điểm trước mở bán**, chia ba nhóm:

| Nhóm | Đặc trưng |
|---|---|
| Độ nổi tiếng / quan tâm | log(người nghe Spotify hằng tháng), log(follower), điểm Google Trends 30 ngày, số năm hoạt động, nghệ sĩ quốc tế |
| Sự kiện & giá | thể loại, thành phố, sức chứa, giá min/max, giá so với mặt bằng thể loại, số hạng vé |
| Bối cảnh | cuối tuần, dịp lễ, số ngày công bố → mở bán, số sự kiện cạnh tranh cùng thể loại ±14 ngày |

Hai biến mục tiêu: **tỷ lệ lấp đầy** fill_rate ∈ [0, 1] (trung bình 0,58; trung vị 0,54) và **sold_out** ∈ {0, 1} (33,9% dương). Hình 1 trình bày phân phối nhãn.

![Hình 1: Phân phối tỷ lệ lấp đầy và theo thể loại](fig1_phan_phoi.png)

*Hình 1. (a) Phân phối tỷ lệ lấp đầy trên 800 sự kiện; (b) tỷ lệ lấp đầy trung bình theo thể loại.*

## 4. Phương pháp

### 4.1. Phát biểu bài toán

Cho vector đặc trưng x của một sự kiện tại thời điểm trước mở bán, học đồng thời: (i) hàm hồi quy f(x) → fill_rate ∈ [0, 1]; (ii) hàm phân lớp g(x) → P(sold_out = 1). Dự báo tỷ lệ lấp đầy thay vì số vé tuyệt đối để chuẩn hóa chênh lệch sức chứa (500 đến 40.000 chỗ); số vé kỳ vọng thu lại bằng f(x) × sức chứa.

### 4.2. Mô hình so sánh

1. **Baseline:** trung bình fill_rate (và tần suất sold-out) theo thể loại trên tập huấn luyện.
2. **Linear/Logistic:** hồi quy Ridge và hồi quy logistic trên đặc trưng one-hot.
3. **Random Forest:** 400 cây.
4. **LightGBM:** 600 vòng boosting, learning rate 0,03, 31 lá, subsample 0,9 — mô hình chính.

### 4.3. Giao thức đánh giá

- **E1 — chia theo thời gian** (RQ1): huấn luyện trên sự kiện 2022–2024 (n = 625), kiểm tra trên 2025 (n = 175), mô phỏng đúng kịch bản triển khai.
- **E2 — chia theo nghệ sĩ** (RQ3): 25% nghệ sĩ chỉ xuất hiện trong tập kiểm tra (n = 212), đo khả năng tổng quát hóa cold-start theo nghệ sĩ.
- **E3 — ablation** (RQ2): lặp lại E1 nhưng loại toàn bộ nhóm đặc trưng độ nổi tiếng/quan tâm.

Mỗi cấu hình chạy 5 hạt giống ngẫu nhiên, báo cáo trung bình ± độ lệch chuẩn. Độ đo: MAE, RMSE, R² (hồi quy); AUC, F1, đường chuẩn định (phân lớp). Không dùng chia ngẫu nhiên để tránh rò rỉ thông tin giữa các sự kiện cùng nghệ sĩ/cùng thời kỳ.

## 5. Kết quả thực nghiệm

### 5.1. RQ1 — So sánh mô hình (E1, chia theo thời gian)

| Mô hình | MAE ↓ | R² ↑ | AUC ↑ | F1 ↑ |
|---|---|---|---|---|
| Baseline (TB theo thể loại) | 0,319 | 0,051 | 0,592 | 0,000 |
| Linear/Logistic | 0,211 | 0,483 | 0,880 | 0,692 |
| Random Forest | 0,172 ± 0,001 | 0,629 | 0,905 ± 0,001 | 0,749 |
| **LightGBM** | **0,162 ± 0,001** | **0,659** | **0,939 ± 0,003** | **0,812** |

LightGBM giảm 49% MAE so với baseline và vượt mô hình tuyến tính 23% — khẳng định quan hệ giữa đặc trưng và cầu có tính phi tuyến, tương tác đáng kể (ví dụ: giá cao chỉ gây hại khi nghệ sĩ chưa đủ nổi tiếng). Đường chuẩn định (Hình 4) cho thấy xác suất sold-out dự báo bám sát tần suất thực tế, tức đầu ra dùng được trực tiếp làm độ tin cậy cho ban tổ chức.

![Hình 2: So sánh mô hình](fig2_so_sanh_mo_hinh.png)

*Hình 2. So sánh bốn mô hình trên E1: (a) MAE hồi quy tỷ lệ lấp đầy; (b) AUC phân lớp sold-out (thanh lỗi: ±1 std trên 5 seed).*

### 5.2. RQ2 — Vai trò của nhóm đặc trưng độ nổi tiếng (E3, ablation)

| Cấu hình LightGBM | MAE ↓ | R² ↑ | AUC ↑ |
|---|---|---|---|
| Đầy đủ đặc trưng | 0,162 | 0,659 | 0,939 |
| **Bỏ nhóm độ nổi tiếng/quan tâm** | 0,320 | −0,147 | 0,556 |

Loại bỏ 5 đặc trưng độ nổi tiếng khiến mô hình **sụp xuống dưới cả baseline** (R² âm, AUC gần ngẫu nhiên): giá, venue và bối cảnh *tự thân không đủ* để dự báo cầu. Phân tích SHAP (Hình 3) nhất quán với kết luận này: log(người nghe Spotify) là đặc trưng chi phối (|SHAP| trung bình 0,171), theo sau là sức chứa (0,138 — sức chứa lớn kéo tỷ lệ lấp đầy xuống), điểm Google Trends (0,038) và giá so với mặt bằng thể loại (0,033, chiều âm đúng lý thuyết co giãn giá).

![Hình 3: SHAP summary](fig3_shap.png)

*Hình 3. Phân bố giá trị SHAP của 12 đặc trưng hàng đầu (mô hình hồi quy, tập kiểm tra E1). Màu đỏ = giá trị đặc trưng cao.*

### 5.3. RQ3 — Tổng quát hóa sang nghệ sĩ mới (E2)

| Mô hình | MAE ↓ | R² ↑ | AUC ↑ | F1 ↑ |
|---|---|---|---|---|
| Baseline | 0,326 | −0,015 | 0,536 | 0,000 |
| Linear/Logistic | 0,223 | 0,433 | 0,834 | 0,637 |
| Random Forest | 0,171 | 0,579 | 0,881 | 0,691 |
| **LightGBM** | **0,171 ± 0,002** | **0,585** | **0,908 ± 0,004** | **0,741** |

Khi toàn bộ nghệ sĩ trong tập kiểm tra chưa từng xuất hiện lúc huấn luyện, hiệu năng LightGBM chỉ giảm nhẹ (AUC 0,939 → 0,908; MAE 0,162 → 0,171). Điều này cho thấy mô hình học quan hệ *đặc trưng → cầu* thay vì ghi nhớ nghệ sĩ cụ thể — tính chất thiết yếu cho kịch bản thực tế nơi nghệ sĩ mới liên tục xuất hiện.

![Hình 4: Calibration](fig4_calibration.png)

*Hình 4. Đường chuẩn định của xác suất sold-out (LightGBM, E1).*

### 5.4. Triển khai hệ thống

Mô hình được đóng gói thành **forecast-service** (Python/FastAPI) trong nền tảng NexaTicket: nhận đặc trưng sự kiện qua REST, trả về tỷ lệ lấp đầy dự báo, xác suất sold-out đã chuẩn định, và ba yếu tố SHAP ảnh hưởng mạnh nhất kèm chiều tác động — phục vụ ban tổ chức ra quyết định chọn venue và khung giá có giải thích.

## 6. Thảo luận và hạn chế

**Hạn chế chính — dữ liệu mô phỏng.** Kết quả định lượng phụ thuộc vào mô hình sinh: quan hệ thật giữa độ nổi tiếng và cầu có thể phi tuyến hơn, nhiễu lớn hơn, và tồn tại yếu tố không mô phỏng được (scandal, hiệu ứng truyền miệng cục bộ). Vì vậy các con số nên đọc như *cận trên lạc quan* của hiệu năng; đóng góp bền vững hơn là khung bài toán, giao thức đánh giá và kết luận định tính về vai trò của tín hiệu quan tâm trực tuyến — vốn nhất quán với các kết quả trên dữ liệu thật ở miền lân cận [1, 2].

**Kiểm duyệt nhãn.** Với sự kiện sold-out, cầu thật không quan sát được (chỉ biết ≥ sức chứa), nên hồi quy tỷ lệ lấp đầy đánh giá thấp cầu của các sự kiện "hot". Hướng xử lý tương lai: mô hình hồi quy Tobit/censored hoặc dùng dữ liệu thị trường thứ cấp làm proxy cho cầu vượt ngưỡng.

**Công việc tiếp theo.** (1) Thay dần dữ liệu mô phỏng bằng dữ liệu thu thập thực từ crawler trạng thái vé đang vận hành; (2) bổ sung đặc trưng sinh bởi mô hình ngôn ngữ lớn (embedding mô tả sự kiện, điểm "độ hợp thị trường" của nghệ sĩ); (3) mở rộng sang dự báo đường cong bán vé theo thời gian sau mở bán, dùng dự báo pre-sale làm prior.

## 7. Kết luận

Bài báo trình bày khung dự báo tổng cầu vé concert tại thời điểm trước mở bán bằng học máy trên đặc trưng công khai. Thực nghiệm trên 800 sự kiện mô phỏng cho thấy LightGBM đạt MAE 0,162 và AUC 0,939, vượt rõ các baseline; nhóm đặc trưng độ nổi tiếng/mức độ quan tâm trực tuyến là điều kiện cần (bỏ đi thì AUC rơi về 0,556); và mô hình tổng quát hóa được sang nghệ sĩ mới (AUC 0,908). Khung bài toán, bộ sinh dữ liệu và dịch vụ dự báo đã được tích hợp vào nền tảng NexaTicket, tạo nền tảng cho việc kiểm chứng trên dữ liệu thương mại thật trong giai đoạn tiếp theo.

## Tài liệu tham khảo

[1] S. Asur, B. A. Huberman, "Predicting the Future with Social Media," *IEEE/WIC/ACM WI-IAT*, 2010.

[2] H. Choi, H. Varian, "Predicting the Present with Google Trends," *Economic Record*, 88(s1), 2012.

[3] T. Chen, C. Guestrin, "XGBoost: A Scalable Tree Boosting System," *KDD*, 2016.

[4] G. Ke et al., "LightGBM: A Highly Efficient Gradient Boosting Decision Tree," *NeurIPS*, 2017.

[5] L. Grinsztajn, E. Oyallon, G. Varoquaux, "Why do tree-based models still outperform deep learning on typical tabular data?" *NeurIPS Datasets and Benchmarks*, 2022.

[6] S. M. Lundberg, S.-I. Lee, "A Unified Approach to Interpreting Model Predictions," *NeurIPS*, 2017.

[7] R. J. Hyndman, G. Athanasopoulos, *Forecasting: Principles and Practice*, 3rd ed., OTexts, 2021.

---

### Phụ lục A. Tái lập kết quả

```
python 01_sinh_du_lieu.py   # sinh dataset_concert.csv (800 sự kiện, seed 42)
python 02_huan_luyen.py     # E1/E2/E3, 5 seed -> results.json
python 03_phan_tich.py      # SHAP + 4 hình + lưu model LightGBM
```
