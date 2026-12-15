# -*- coding: utf-8 -*-
"""Sinh dataset mô phỏng 800 sự kiện concert cho bài toán dự báo tổng cầu trước mở bán.

Mô hình cầu tiềm ẩn (latent demand):
  log(demand) = f(độ nổi tiếng nghệ sĩ, trend, giá tương đối, bối cảnh sự kiện) + nhiễu
  fill_rate  = min(demand / capacity, 1)
  sold_out   = demand >= capacity   (nhãn bị kiểm duyệt: không quan sát được cầu vượt sức chứa)

Mọi đặc trưng là giá trị "biết được trước khi mở bán".
"""
import numpy as np
import pandas as pd

rng = np.random.default_rng(42)
N = 800

GENRES = ["pop", "rock", "edm", "ballad", "rap", "indie"]
GENRE_P = [0.30, 0.15, 0.15, 0.20, 0.12, 0.08]
# hệ số sức hút nền theo thể loại (pop/ballad bán tốt hơn ở VN)
GENRE_BASE = {"pop": 0.25, "rock": 0.00, "edm": 0.10, "ballad": 0.20, "rap": 0.05, "indie": -0.15}

CITIES = ["HCM", "HN", "DN", "khac"]
CITY_P = [0.45, 0.35, 0.10, 0.10]
CITY_BASE = {"HCM": 0.20, "HN": 0.15, "DN": -0.10, "khac": -0.25}

# ---------- Đặc trưng ----------
genre = rng.choice(GENRES, N, p=GENRE_P)
city = rng.choice(CITIES, N, p=CITY_P)

# Độ nổi tiếng nghệ sĩ: log-normal, 10 nghìn -> 60 triệu monthly listeners
log_listeners = rng.normal(13.0, 1.8, N)  # ln(listeners)
listeners = np.exp(log_listeners).clip(5e3, 8e7)
followers = (listeners * np.exp(rng.normal(-0.7, 0.4, N))).clip(1e3, 5e7)
years_active = rng.integers(1, 25, N)
is_international = rng.binomial(1, 0.22, N)
# nghệ sĩ quốc tế đến VN thường thuộc nhóm rất nổi tiếng
listeners = np.where(is_international == 1, listeners * np.exp(rng.normal(1.0, 0.5, N)), listeners).clip(5e3, 1e8)
log_listeners = np.log(listeners)

# Google Trends (0-100): tương quan với listeners + nhiễu (viral cục bộ)
trend_score = (
    8 + 10 * (log_listeners - 9) / 9 * 6 + rng.normal(0, 14, N)
).clip(0, 100)

# Venue
capacity = rng.choice([500, 1200, 2500, 5000, 10000, 20000, 40000],
                      N, p=[0.18, 0.22, 0.20, 0.18, 0.12, 0.07, 0.03])
# ban tổ chức có lý trí: nghệ sĩ nổi hơn -> venue to hơn (tương quan, không hoàn hảo)
cap_rank = pd.Series(capacity).rank(pct=True).to_numpy()
pop_rank = pd.Series(log_listeners).rank(pct=True).to_numpy()
# trộn lại để capacity lệch về phía nghệ sĩ nổi
mix = 0.55 * pop_rank + 0.45 * rng.random(N)
capacity = np.sort(capacity)[np.argsort(np.argsort(mix))]

# Giá
genre_price_med = {"pop": 1.8, "rock": 1.4, "edm": 1.6, "ballad": 1.7, "rap": 1.5, "indie": 0.9}  # triệu VND
price_med = np.array([genre_price_med[g] for g in genre])
price_min = (price_med * np.exp(rng.normal(-0.35, 0.3, N)) * (1 + 0.8 * is_international)).round(2)
price_max = (price_min * np.exp(rng.normal(1.0, 0.3, N))).round(2)
price_rel = price_min / price_med  # giá so với mặt bằng thể loại
n_tiers = rng.integers(2, 8, N)

# Bối cảnh
event_date = pd.to_datetime("2022-01-01") + pd.to_timedelta(rng.integers(0, 4 * 365, N), unit="D")
is_weekend = (event_date.day_of_week >= 5).astype(int)
is_holiday_window = rng.binomial(1, 0.12, N)
days_announce_to_sale = rng.integers(3, 60, N)
n_competing = rng.poisson(1.2, N)

# ---------- Mô hình cầu tiềm ẩn ----------
g_base = np.array([GENRE_BASE[g] for g in genre])
c_base = np.array([CITY_BASE[c] for c in city])

log_demand = (
    1.2                                  # hằng số
    + 0.78 * (log_listeners - 13.0)      # độ nổi tiếng: yếu tố mạnh nhất
    + 0.012 * trend_score                # buzz trước mở bán
    + 0.35 * is_international
    + g_base + c_base
    - 0.55 * np.log(price_rel)           # co giãn giá
    + 0.18 * is_weekend
    + 0.22 * is_holiday_window
    - 0.07 * n_competing                 # cạnh tranh cùng kỳ
    + 0.05 * np.log1p(days_announce_to_sale)  # thời gian truyền thông
    + rng.normal(0, 0.55, N)             # nhiễu không quan sát được
)
demand = np.exp(log_demand) * 150  # scale về số người (hiệu chỉnh để ~25-30% sold-out)

fill_rate = np.minimum(demand / capacity, 1.0)
sold_out = (demand >= capacity).astype(int)

df = pd.DataFrame({
    "event_id": np.arange(N),
    "event_date": event_date,
    "artist_id": rng.integers(0, 320, N),  # ~320 nghệ sĩ, có nghệ sĩ diễn nhiều show
    "log_listeners": log_listeners.round(3),
    "log_followers": np.log(followers).round(3),
    "trend_score": trend_score.round(1),
    "years_active": years_active,
    "is_international": is_international,
    "genre": genre,
    "city": city,
    "capacity": capacity,
    "price_min": price_min,
    "price_max": price_max,
    "price_rel_genre": price_rel.round(3),
    "n_tiers": n_tiers,
    "is_weekend": is_weekend,
    "is_holiday_window": is_holiday_window,
    "days_announce_to_sale": days_announce_to_sale,
    "n_competing_events": n_competing,
    "fill_rate": fill_rate.round(4),
    "sold_out": sold_out,
})

df.to_csv("dataset_concert.csv", index=False)
print(f"Đã sinh {len(df)} sự kiện")
print(f"Tỷ lệ sold-out: {df.sold_out.mean():.1%}")
print(f"Fill rate trung bình: {df.fill_rate.mean():.3f} | trung vị: {df.fill_rate.median():.3f}")
print(df.groupby("genre", observed=True).fill_rate.mean().round(3))
