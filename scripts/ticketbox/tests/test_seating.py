import math

import seating


def test_phan_loai_dia_diem():
    assert seating.is_seated_venue("Nhà Hát Kịch IDECAF")
    assert seating.is_seated_venue("Sân Khấu Kịch Hồng Vân")
    assert seating.is_seated_venue("Trung tâm Hội nghị Quốc gia")
    assert not seating.is_seated_venue("Đối diện Nhà hát Thành phố")
    assert not seating.is_seated_venue("Từ Lâu Space - Phú Nhuận")
    assert not seating.is_seated_venue("Sân vận động Mỹ Đình")
    assert not seating.is_seated_venue("DMB Coffee")


def test_co_khan_phong():
    assert seating.venue_size("Nhà Hát Hòa Bình") == "large"
    assert seating.venue_size("Nhà hát Bến Thành") == "medium"
    assert seating.venue_size("Sân Khấu Kịch Hồng Vân") == "small"


def test_so_do_hop_le_voi_catalog():
    for bands in range(1, 7):
        layout = seating.theatre_layout(bands, "medium")
        zones = layout["zones"]
        assert len(zones) == bands
        assert len({z["zoneCode"] for z in zones}) == bands
        assert all(len(z["zoneCode"]) <= 16 and z["kind"] == "SEATED" and z["rowCount"] >= 3 for z in zones)
        # Dải sau nằm SAU dải trước, có lối đi ở giữa: không chồng ghế.
        for front, back in zip(zones, zones[1:]):
            last_row = front["innerRadius"] + (front["rowCount"] - 1) * seating.ROW_PITCH
            assert back["innerRadius"] > last_row + 1
        # Sân khấu nằm trước hàng đầu, không đè lên ghế.
        stage = layout["stage"]
        assert stage["y"] + stage["height"] / 2 < zones[0]["innerRadius"] * math.sin(math.radians(seating.ARC_START))


def test_hang_dat_nhat_gan_san_khau_va_dai_nao_cung_co_gia():
    cheap_first = [{"name": "Thường", "priceVnd": 200}, {"name": "VIP", "priceVnd": 500}]
    assert [t["name"] for t in seating.assign_tiers(cheap_first, 2)] == ["VIP", "Thường"]
    assert [t["name"] for t in seating.assign_tiers(cheap_first, 4)] == ["VIP", "VIP", "Thường", "Thường"]
    assert [t["name"] for t in seating.assign_tiers(cheap_first[:1], 3)] == ["Thường"] * 3


def test_assign_tiers_cung_gia_theo_ten_tu_nhien():
    cheap_first = [
        {"name": "FELLOW-D2", "priceVnd": 1_200_000},
        {"name": "FELLOW-C3", "priceVnd": 1_200_000},
        {"name": "FRIEND-B1", "priceVnd": 1_800_000},
        {"name": "FRIEND-B0", "priceVnd": 1_800_000},
    ]
    names = [t["name"] for t in seating.assign_tiers(cheap_first, 4)]
    assert names == ["FRIEND-B0", "FRIEND-B1", "FELLOW-C3", "FELLOW-D2"]
