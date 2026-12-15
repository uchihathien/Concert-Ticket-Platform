# -*- coding: utf-8 -*-
"""Huấn luyện & đánh giá: baseline, Linear/Logistic, Random Forest, LightGBM.

Thí nghiệm:
  E1 (RQ1): so sánh mô hình, chia theo THỜI GIAN (train: 2022-2024, test: 2025)
  E2 (RQ3): chia theo NGHỆ SĨ (nghệ sĩ test không xuất hiện trong train)
  E3 (RQ2): ablation - bỏ nhóm đặc trưng độ nổi tiếng/social
Mỗi cấu hình chạy 5 seed, báo mean ± std. Kết quả ghi ra results.json.
"""
import json
import numpy as np
import pandas as pd
import lightgbm as lgb
from sklearn.ensemble import RandomForestRegressor, RandomForestClassifier
from sklearn.linear_model import Ridge, LogisticRegression
from sklearn.metrics import mean_absolute_error, root_mean_squared_error, r2_score, roc_auc_score, f1_score
from sklearn.preprocessing import OneHotEncoder
from sklearn.compose import ColumnTransformer
from sklearn.pipeline import make_pipeline

df = pd.read_csv("dataset_concert.csv", parse_dates=["event_date"])

CAT = ["genre", "city"]
POP_FEATS = ["log_listeners", "log_followers", "trend_score", "years_active", "is_international"]
OTHER_NUM = ["capacity", "price_min", "price_max", "price_rel_genre", "n_tiers",
             "is_weekend", "is_holiday_window", "days_announce_to_sale", "n_competing_events"]
ALL_FEATS = POP_FEATS + OTHER_NUM + CAT

SEEDS = [0, 1, 2, 3, 4]


def make_xy(d, feats):
    X = d[feats].copy()
    for c in CAT:
        if c in feats:
            X[c] = X[c].astype("category")
    return X, d["fill_rate"].to_numpy(), d["sold_out"].to_numpy()


def sk_pipe(model, feats):
    cats = [c for c in CAT if c in feats]
    ct = ColumnTransformer(
        [("oh", OneHotEncoder(handle_unknown="ignore"), cats)], remainder="passthrough")
    return make_pipeline(ct, model)


def eval_reg(y, p):
    return {"MAE": mean_absolute_error(y, p), "RMSE": root_mean_squared_error(y, p), "R2": r2_score(y, p)}


def eval_clf(y, prob):
    pred = (prob >= 0.5).astype(int)
    return {"AUC": roc_auc_score(y, prob), "F1": f1_score(y, pred)}


def run_models(tr, te, feats, tag, results):
    Xtr, ytr_r, ytr_c = make_xy(tr, feats)
    Xte, yte_r, yte_c = make_xy(te, feats)

    # Baseline: trung bình fill_rate theo thể loại / tỷ lệ sold-out theo thể loại
    gm = tr.groupby("genre", observed=True)["fill_rate"].mean()
    gp = tr.groupby("genre", observed=True)["sold_out"].mean()
    p_r = te["genre"].map(gm).fillna(tr["fill_rate"].mean()).to_numpy()
    p_c = te["genre"].map(gp).fillna(tr["sold_out"].mean()).to_numpy()
    results.setdefault(tag, {}).setdefault("Baseline (TB theo thể loại)", []).append(
        {**eval_reg(yte_r, np.clip(p_r, 0, 1)), **eval_clf(yte_c, p_c)})

    for seed in SEEDS:
        row = {}
        # Linear / Logistic
        m = sk_pipe(Ridge(alpha=1.0, random_state=seed), feats).fit(Xtr, ytr_r)
        row_lin = eval_reg(yte_r, np.clip(m.predict(Xte), 0, 1))
        m = sk_pipe(LogisticRegression(max_iter=2000, random_state=seed), feats).fit(Xtr, ytr_c)
        row_lin.update(eval_clf(yte_c, m.predict_proba(Xte)[:, 1]))
        results[tag].setdefault("Linear/Logistic", []).append(row_lin)

        # Random Forest
        m = sk_pipe(RandomForestRegressor(n_estimators=400, random_state=seed, n_jobs=-1), feats).fit(Xtr, ytr_r)
        row_rf = eval_reg(yte_r, np.clip(m.predict(Xte), 0, 1))
        m = sk_pipe(RandomForestClassifier(n_estimators=400, random_state=seed, n_jobs=-1), feats).fit(Xtr, ytr_c)
        row_rf.update(eval_clf(yte_c, m.predict_proba(Xte)[:, 1]))
        results[tag].setdefault("Random Forest", []).append(row_rf)

        # LightGBM
        reg = lgb.LGBMRegressor(n_estimators=600, learning_rate=0.03, num_leaves=31,
                                min_child_samples=15, subsample=0.9, colsample_bytree=0.8,
                                random_state=seed, verbose=-1)
        reg.fit(Xtr, ytr_r)
        row_l = eval_reg(yte_r, np.clip(reg.predict(Xte), 0, 1))
        clf = lgb.LGBMClassifier(n_estimators=600, learning_rate=0.03, num_leaves=31,
                                 min_child_samples=15, subsample=0.9, colsample_bytree=0.8,
                                 random_state=seed, verbose=-1)
        clf.fit(Xtr, ytr_c)
        row_l.update(eval_clf(yte_c, clf.predict_proba(Xte)[:, 1]))
        results[tag].setdefault("LightGBM", []).append(row_l)
    return results


results = {}

# ----- E1: chia theo thời gian -----
tr = df[df.event_date < "2025-01-01"]
te = df[df.event_date >= "2025-01-01"]
print(f"E1 time-split: train={len(tr)}, test={len(te)}")
run_models(tr, te, ALL_FEATS, "E1_time", results)

# ----- E2: chia theo nghệ sĩ -----
rng = np.random.default_rng(7)
artists = df.artist_id.unique()
test_artists = rng.choice(artists, int(0.25 * len(artists)), replace=False)
tr2 = df[~df.artist_id.isin(test_artists)]
te2 = df[df.artist_id.isin(test_artists)]
print(f"E2 artist-split: train={len(tr2)}, test={len(te2)}")
run_models(tr2, te2, ALL_FEATS, "E2_artist", results)

# ----- E3: ablation bỏ nhóm độ nổi tiếng/social -----
feats_no_pop = [f for f in ALL_FEATS if f not in POP_FEATS]
run_models(tr, te, feats_no_pop, "E3_no_popularity", results)


def agg(rows):
    keys = rows[0].keys()
    return {k: {"mean": float(np.mean([r[k] for r in rows])),
                "std": float(np.std([r[k] for r in rows]))} for k in keys}


summary = {tag: {model: agg(rows) for model, rows in models.items()}
           for tag, models in results.items()}
with open("results.json", "w", encoding="utf-8") as f:
    json.dump(summary, f, ensure_ascii=False, indent=2)

for tag, models in summary.items():
    print(f"\n=== {tag} ===")
    for model, m in models.items():
        print(f"{model:32s} MAE={m['MAE']['mean']:.4f}±{m['MAE']['std']:.4f} "
              f"R2={m['R2']['mean']:.3f} AUC={m['AUC']['mean']:.3f} F1={m['F1']['mean']:.3f}")
