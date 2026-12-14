"""Sơ đồ ghế NGỒI tự dựng cho các địa điểm kiểu nhà hát.

Ticketbox chỉ cho xem sơ đồ chọn ghế sau khi đăng nhập và qua captcha, nên script không lấy được sơ
đồ thật. Thay vào đó, địa điểm nào trông như khán phòng (nhà hát, sân khấu kịch, hội trường…) được
dựng một khán phòng vòng cung theo đúng mô hình của Catalog (`PUT /venues/{id}/zones`):

* Sân khấu ở trên, các dải ghế là cung tròn quây quanh nó, gần → xa.
* Mỗi dải là một khu NGỒI. Hạng vé đắt nhất ngồi dải gần sân khấu nhất — đúng thói quen của khán
  phòng thật và của chính sơ đồ Ticketbox.
* Kích thước khán phòng ước theo loại địa điểm (nhà hát lớn / hội trường / sân khấu kịch nhỏ). Đây
  là số MINH HOẠ, không phải số ghế thật của địa điểm — báo cáo chuẩn hoá ghi rõ điều đó.

Đơn vị toạ độ là "một ghế" (xem `ZoneLayout` bên catalog): hai ghế cạnh nhau cách nhau 1, hai hàng
cách nhau ROW_PITCH = 1.4.
"""

from __future__ import annotations

import math
import re

from tb_common import fold

ROW_PITCH = 1.4  # khớp ZoneLayout.ROW_PITCH của catalog
SEAT_SPACING = 1.1  # chừa chút khoảng giữa hai ghế ở hàng đầu mỗi dải
ARC_START, ARC_END = 55.0, 125.0  # 90° là hướng thẳng xuống (trục y của SVG) — khán giả nhìn lên sân khấu
BAND_CODES = "ABCDEF"

# Tên địa điểm (đã bỏ dấu) cho thấy đây là một khán phòng có ghế ngồi.
SEATED_VENUE = re.compile(
    r"nha hat|san khau|kich|idecaf|hoi truong|khan phong|thinh phong|auditorium|theat|opera|"
    r"nhac vien|hoc vien am nhac|cung van hoa|nha van hoa|trung tam hoi nghi|convention|"
    r"rap |cinema|hong van|thien dang|ben thanh|hoa binh|tran huu trang|kim ma|"
    r"au co|thanh nien|cong nhan"
)

# Địa điểm khớp từ khoá trên nhưng thật ra là sân ngoài trời / quán: giữ khu đứng.
NOT_SEATED = re.compile(r"doi dien|xe buyt|space\b|san van dong|stadium|cong vien|park|pho di bo|bai bien|coffee|cafe|quan |bar\b|rooftop")

LARGE = re.compile(r"hoa binh|nha hat lon|opera|trung tam hoi nghi|convention|cung van hoa|quan doi|thanh nien")
MEDIUM = re.compile(r"giao huong|ben thanh|tran huu trang|hoi truong|nhac vien|hoc vien|au co|kim ma|cong nhan|auditorium")

# (bán kính hàng đầu, tổng số hàng) theo cỡ khán phòng
SIZES = {"large": (24.0, 24), "medium": (18.0, 18), "small": (14.0, 13)}


def is_seated_venue(name: str | None) -> bool:
    folded = fold(name or "")
    return bool(SEATED_VENUE.search(folded)) and not NOT_SEATED.search(folded)


def venue_size(name: str | None) -> str:
    folded = fold(name or "")
    if LARGE.search(folded):
        return "large"
    if MEDIUM.search(folded):
        return "medium"
    return "small"


def rows_per_band(total_rows: int, bands: int) -> list[int]:
    """Dải sau nhiều hàng hơn dải trước (hạng rẻ đông người hơn), mỗi dải ít nhất 3 hàng — địa điểm
    nhiều hạng vé thì khán phòng sâu thêm chứ không ép mỗi dải còn hai hàng mỏng dính."""
    weights = [1 + 0.5 * index for index in range(bands)]
    scale = total_rows / sum(weights)
    rows = [max(3, round(weight * scale)) for weight in weights]
    return rows


def theatre_layout(bands: int, size: str = "small") -> dict:
    """Sân khấu + `bands` dải ghế cung tròn; trả đúng thân của `PUT /venues/{id}/zones`."""
    if not 1 <= bands <= len(BAND_CODES):
        raise ValueError(f"số dải ghế phải trong 1..{len(BAND_CODES)}")
    first_radius, total_rows = SIZES[size]
    span = math.radians(ARC_END - ARC_START)

    zones = []
    radius = first_radius
    for index, rows in enumerate(rows_per_band(total_rows, bands)):
        seats = max(8, round(radius * span / SEAT_SPACING))
        code = BAND_CODES[index]
        zones.append({
            "zoneCode": f"KHU-{code}",
            "name": f"Khu {code}" + (" (gần sân khấu)" if index == 0 and bands > 1 else ""),
            "kind": "SEATED",
            "rowCount": rows,
            "seatsPerRow": seats,
            "sortOrder": index + 1,
            "layoutShape": "ARC",
            "originX": 0.0,
            "originY": 0.0,
            "innerRadius": round(radius, 2),
            "startAngleDeg": ARC_START,
            "endAngleDeg": ARC_END,
        })
        # Hàng cuối của dải này, cộng một lối đi ngang (một khoảng hàng) trước dải sau.
        radius += rows * ROW_PITCH + ROW_PITCH

    # Sân khấu nằm trong lòng cung, mép trước cách hàng đầu ~4 đơn vị; rộng gần bằng dây cung hàng đầu.
    chord = 2 * first_radius * math.sin(span / 2)
    stage_depth = 5.0
    stage = {
        "shape": "RECTANGLE",
        "x": 0.0,
        "y": round(first_radius - 4 - stage_depth / 2, 2),
        "width": round(chord * 0.85, 1),
        "height": stage_depth,
    }
    return {"stage": stage, "zones": zones, "size": size}


def capacity(zone: dict) -> int:
    return zone["rowCount"] * zone["seatsPerRow"]


def _natural(text: str) -> list:
    """Khoá sắp xếp tự nhiên: "B2" trước "B10"."""
    return [int(part) if part.isdigit() else part.casefold() for part in re.split(r"(\d+)", text)]


def assign_tiers(tiers_cheap_first: list[dict], bands: int) -> list[dict]:
    """Hạng vé cho từng dải, dải gần sân khấu trước.

    Hạng đắt nhất vào dải A. Sự kiện có ít hạng hơn số dải của địa điểm thì hạng rẻ nhất phủ các dải
    còn lại phía sau — dải nào cũng có giá, không có ghế "không bán" trên sơ đồ.
    """
    # Đắt trước; cùng giá thì theo tên tự nhiên ("FRIEND-B0" trước "FRIEND-B1"). Chỉ đảo ngược danh
    # sách rẻ-trước thì các hạng cùng giá cũng bị đảo theo: B1 vào Khu A còn B0 lại ở Khu B.
    desc = sorted(tiers_cheap_first, key=lambda tier: (-tier["priceVnd"], _natural(tier["name"])))
    count = len(desc)
    return [desc[min(count - 1, band * count // bands)] for band in range(bands)]
