# -*- coding: utf-8 -*-
"""SHAP + các hình cho bài báo: phân phối nhãn, so sánh mô hình, SHAP summary, calibration."""
import json
import numpy as np
import pandas as pd
import lightgbm as lgb
import shap
import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt
from sklearn.calibration import calibration_curve

plt.rcParams.update({"font.size": 11, "figure.dpi": 150})

df = pd.read_csv("dataset_concert.csv", parse_dates=["event_date"])
CAT = ["genre", "city"]
FEATS = ["log_listeners", "log_followers", "trend_score", "years_active", "is_international",
         "capacity", "price_min", "price_max", "price_rel_genre", "n_tiers",
         "is_weekend", "is_holiday_window", "days_announce_to_sale", "n_competing_events",
         "genre", "city"]

VI_NAMES = {
    "log_listeners": "log(người nghe Spotify)", "log_followers": "log(follower)",
    "trend_score": "Điểm Google Trends", "years_active": "Số năm hoạt động",
    "is_international": "Nghệ sĩ quốc tế", "capacity": "Sức chứa venue",
    "price_min": "Giá vé thấp nhất", "price_max": "Giá vé cao nhất",
    "price_rel_genre": "Giá so với mặt bằng thể loại", "n_tiers": "Số hạng vé",
    "is_weekend": "Cuối tuần", "is_holiday_window": "Dịp lễ",
    "days_announce_to_sale": "Số ngày công bố → mở bán", "n_competing_events": "Số sự kiện cạnh tranh",
    "genre": "Thể loại", "city": "Thành phố",
}

tr = df[df.event_date < "2025-01-01"]
te = df[df.event_date >= "2025-01-01"]


def make_x(d):
    X = d[FEATS].copy()
    for c in CAT:
        X[c] = X[c].astype("category")
    return X


Xtr, Xte = make_x(tr), make_x(te)

reg = lgb.LGBMRegressor(n_estimators=600, learning_rate=0.03, num_leaves=31,
                        min_child_samples=15, subsample=0.9, colsample_bytree=0.8,
                        random_state=0, verbose=-1).fit(Xtr, tr.fill_rate)
clf = lgb.LGBMClassifier(n_estimators=600, learning_rate=0.03, num_leaves=31,
                         min_child_samples=15, subsample=0.9, colsample_bytree=0.8,
                         random_state=0, verbose=-1).fit(Xtr, tr.sold_out)
reg.booster_.save_model("model_fill_rate.txt")
clf.booster_.save_model("model_sold_out.txt")

# ---- Hình 1: phân phối fill rate ----
fig, axes = plt.subplots(1, 2, figsize=(10, 3.6))
axes[0].hist(df.fill_rate, bins=30, color="#4C72B0", edgecolor="white")
axes[0].set_xlabel("Tỷ lệ lấp đầy")
axes[0].set_ylabel("Số sự kiện")
axes[0].set_title("(a) Phân phối tỷ lệ lấp đầy")
order = df.groupby("genre", observed=True).fill_rate.mean().sort_values()
axes[1].barh(order.index, order.values, color="#55A868")
axes[1].set_xlabel("Tỷ lệ lấp đầy trung bình")
axes[1].set_title("(b) Theo thể loại")
fig.tight_layout()
fig.savefig("fig1_phan_phoi.png", bbox_inches="tight")

# ---- Hình 2: so sánh mô hình (từ results.json) ----
with open("results.json", encoding="utf-8") as f:
    res = json.load(f)
models = ["Baseline (TB theo thể loại)", "Linear/Logistic", "Random Forest", "LightGBM"]
labels = ["Baseline", "Linear/Logistic", "Random Forest", "LightGBM"]
mae = [res["E1_time"][m]["MAE"]["mean"] for m in models]
mae_s = [res["E1_time"][m]["MAE"]["std"] for m in models]
auc = [res["E1_time"][m]["AUC"]["mean"] for m in models]
auc_s = [res["E1_time"][m]["AUC"]["std"] for m in models]
fig, axes = plt.subplots(1, 2, figsize=(10, 3.6))
axes[0].bar(labels, mae, yerr=mae_s, color="#4C72B0", capsize=4)
axes[0].set_ylabel("MAE (thấp hơn = tốt hơn)")
axes[0].set_title("(a) Hồi quy tỷ lệ lấp đầy")
axes[0].tick_params(axis="x", rotation=12)
axes[1].bar(labels, auc, yerr=auc_s, color="#C44E52", capsize=4)
axes[1].set_ylabel("AUC (cao hơn = tốt hơn)")
axes[1].set_ylim(0.5, 1.0)
axes[1].set_title("(b) Phân lớp sold-out")
axes[1].tick_params(axis="x", rotation=12)
fig.tight_layout()
fig.savefig("fig2_so_sanh_mo_hinh.png", bbox_inches="tight")

# ---- Hình 3: SHAP summary (hồi quy) ----
explainer = shap.TreeExplainer(reg)
sv = explainer.shap_values(Xte)
Xte_vi = Xte.rename(columns=VI_NAMES)
plt.figure()
shap.summary_plot(sv, Xte_vi, show=False, max_display=12)
plt.gcf().set_size_inches(8, 5.5)
plt.tight_layout()
plt.savefig("fig3_shap.png", bbox_inches="tight", dpi=150)
plt.close("all")

# ---- Hình 4: calibration curve (phân lớp) ----
prob = clf.predict_proba(Xte)[:, 1]
frac, mean_pred = calibration_curve(te.sold_out, prob, n_bins=8)
fig, ax = plt.subplots(figsize=(4.6, 4.2))
ax.plot([0, 1], [0, 1], "--", color="gray", label="Hoàn hảo")
ax.plot(mean_pred, frac, "o-", color="#4C72B0", label="LightGBM")
ax.set_xlabel("Xác suất dự báo sold-out")
ax.set_ylabel("Tần suất sold-out thực tế")
ax.set_title("Đường chuẩn định (calibration)")
ax.legend()
fig.tight_layout()
fig.savefig("fig4_calibration.png", bbox_inches="tight")

# Top đặc trưng theo SHAP (để chèn số liệu vào bài)
imp = pd.Series(np.abs(sv).mean(axis=0), index=FEATS).sort_values(ascending=False)
imp.to_csv("shap_importance.csv")
print("Top 8 đặc trưng theo |SHAP| trung bình:")
print(imp.head(8).round(4))
print("\nĐã lưu 4 hình + 2 model + shap_importance.csv")
