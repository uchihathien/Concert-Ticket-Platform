// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.catalog.infrastructure.seed;

import static com.nexaticket.catalog.infrastructure.seed.DemoCatalogSeeder.SeedStatus.PUBLISHED;
import static com.nexaticket.catalog.infrastructure.seed.DemoCatalogSeeder.ZoneSpec.seated;
import static com.nexaticket.catalog.infrastructure.seed.DemoCatalogSeeder.ZoneSpec.standing;

import com.nexaticket.catalog.infrastructure.seed.DemoCatalogSeeder.EventSpec;
import com.nexaticket.catalog.infrastructure.seed.DemoCatalogSeeder.PriceSpec;
import com.nexaticket.catalog.infrastructure.seed.DemoCatalogSeeder.SessionSpec;
import com.nexaticket.catalog.infrastructure.seed.DemoCatalogSeeder.VenueSpec;
import java.time.DayOfWeek;
import java.util.List;

/**
 * Phần mở rộng của catalog mẫu: các sự kiện viết theo đúng cách sàn vé Việt Nam đăng sự kiện —
 * concert, workshop công nghệ, giải chạy, kịch và hài độc thoại ở TP.HCM, Hà Nội, Đà Nẵng.
 *
 * <p>Những chi tiết làm sự kiện trông thật: hạng vé SVIP/VIP/GA/CAT, giải chạy chia vé theo cự ly,
 * suất rơi đúng tối thứ Bảy hay sáng Chủ nhật lúc 19:30 / 05:00, mô tả có line-up, lịch trình,
 * lưu ý và đơn vị tổ chức.
 *
 * <p><b>Nghệ sĩ, diễn giả và đơn vị tổ chức đều hư cấu</b> — không đăng một sự kiện bịa đặt dưới
 * tên người hay thương hiệu có thật. Địa điểm lớn là địa điểm thật; không gian nhỏ (club, coworking)
 * là tên tự đặt và chỉ ghi tới quận.
 *
 * <p>Sinh bằng script; sửa tay vẫn được, chỉ cần giữ slug không trùng với {@link DemoData} và mỗi
 * sự kiện có ảnh trong {@link DemoPosterPhotos}.
 */
final class DemoDataExtra {

    private DemoDataExtra() {}

    private static String poster(String seed) {
        return "https://picsum.photos/seed/nexaticket-" + seed + "/1200/675";
    }

    static final List<VenueSpec> VENUES = List.of(
            new VenueSpec(
                    "nha-hat-tp-hcm",
                    "Nhà hát Thành phố Hồ Chí Minh",
                    "TP. Hồ Chí Minh",
                    "7 Công trường Lam Sơn, Quận 1, TP. Hồ Chí Minh",
                    List.of(
                            seated("A", "Tầng trệt", 14, 22),
                            seated("B", "Lầu 1", 6, 20),
                            seated("C", "Lầu 2", 4, 18))),
            new VenueSpec(
                    "nha-hat-ben-thanh",
                    "Nhà hát Bến Thành",
                    "TP. Hồ Chí Minh",
                    "6 Mạc Đĩnh Chi, Quận 1, TP. Hồ Chí Minh",
                    List.of(seated("A", "Khu chính", 16, 24), seated("B", "Khu sau", 8, 22))),
            new VenueSpec(
                    "secc",
                    "Trung tâm Hội chợ và Triển lãm Sài Gòn (SECC)",
                    "TP. Hồ Chí Minh",
                    "799 Nguyễn Văn Linh, Quận 7, TP. Hồ Chí Minh",
                    List.of(
                            seated("VIP", "Hàng ghế VIP", 4, 20),
                            seated("STD", "Khu tiêu chuẩn", 18, 26),
                            standing("GA", "Khu đứng", 1500))),
            new VenueSpec(
                    "lespace",
                    "Trung tâm Văn hóa Pháp L'Espace",
                    "Hà Nội",
                    "24 Tràng Tiền, Hoàn Kiếm, Hà Nội",
                    List.of(seated("A", "Khán phòng", 10, 16))),
            new VenueSpec(
                    "cung-quan-ngua",
                    "Cung Điền kinh trong nhà Quần Ngựa",
                    "Hà Nội",
                    "30 Văn Cao, Ba Đình, Hà Nội",
                    List.of(
                            standing("GA", "Sàn thi đấu (vé đứng)", 1500),
                            seated("KA", "Khán đài A", 12, 24),
                            seated("KB", "Khán đài B", 12, 24))),
            new VenueSpec(
                    "nha-hat-trung-vuong",
                    "Nhà hát Trưng Vương",
                    "Đà Nẵng",
                    "35A Phan Châu Trinh, Hải Châu, Đà Nẵng",
                    List.of(seated("A", "Khu chính", 14, 22), seated("B", "Ban công", 6, 20))),
            new VenueSpec(
                    "quang-truong-lam-vien",
                    "Quảng trường Lâm Viên",
                    "Đà Lạt",
                    "Đường Trần Quốc Toản, Phường 10, Đà Lạt, Lâm Đồng",
                    List.of(standing("VIP", "Khu VIP sát sân khấu", 400), standing("GA", "Khu phổ thông", 3000))),
            new VenueSpec(
                    "svd-phu-tho",
                    "Sân vận động Phú Thọ",
                    "TP. Hồ Chí Minh",
                    "1 Lữ Gia, Quận 11, TP. Hồ Chí Minh",
                    List.of(
                            standing("SVIP", "SVIP — Fanzone sát sân khấu", 500),
                            standing("VIP", "VIP — Khu đứng trước", 1500),
                            standing("GA", "GA — Khu đứng sau", 4000),
                            seated("CAT1", "CAT 1 — Khán đài A", 15, 30),
                            seated("CAT2", "CAT 2 — Khán đài B", 15, 30))),
            new VenueSpec(
                    "svd-hang-day",
                    "Sân vận động Hàng Đẫy",
                    "Hà Nội",
                    "9 Trịnh Hoài Đức, Đống Đa, Hà Nội",
                    List.of(
                            standing("SVIP", "SVIP — Fanzone sát sân khấu", 500),
                            standing("VIP", "VIP — Khu đứng trước", 1500),
                            standing("GA", "GA — Khu đứng sau", 4000),
                            seated("CAT1", "CAT 1 — Khán đài A", 15, 30),
                            seated("CAT2", "CAT 2 — Khán đài B", 15, 30))),
            new VenueSpec(
                    "kho-am-thanh",
                    "Kho Âm Thanh Live House",
                    "Hà Nội",
                    "Quận Tây Hồ, Hà Nội",
                    List.of(standing("GA", "Vé đứng", 400), seated("BAN", "Ban công (có ghế)", 3, 16))),
            new VenueSpec(
                    "sky-lounge-song-han",
                    "Sky Lounge Sông Hàn",
                    "Đà Nẵng",
                    "Quận Sơn Trà, Đà Nẵng",
                    List.of(seated("VIP", "Bàn sát sân khấu", 3, 12), seated("STD", "Ghế thường", 6, 14))),
            new VenueSpec(
                    "the-hub-q1",
                    "The Hub Workspace",
                    "TP. Hồ Chí Minh",
                    "Quận 1, TP. Hồ Chí Minh",
                    List.of(seated("VIP", "Hàng đầu", 2, 12), seated("STD", "Khu tham dự", 8, 12))),
            new VenueSpec(
                    "tech-space-cau-giay",
                    "Tech Space Cầu Giấy",
                    "Hà Nội",
                    "Quận Cầu Giấy, Hà Nội",
                    List.of(seated("VIP", "Hàng đầu", 2, 12), seated("STD", "Khu tham dự", 8, 12))),
            new VenueSpec(
                    "song-han-startup-space",
                    "Không gian Khởi nghiệp Sông Hàn",
                    "Đà Nẵng",
                    "Quận Hải Châu, Đà Nẵng",
                    List.of(seated("VIP", "Hàng đầu", 2, 12), seated("STD", "Khu tham dự", 6, 12))),
            new VenueSpec(
                    "idecaf",
                    "Sân khấu kịch IDECAF",
                    "TP. Hồ Chí Minh",
                    "28 Lê Thánh Tôn, Quận 1, TP. Hồ Chí Minh",
                    List.of(
                            seated("A", "Khu A (hàng đầu)", 8, 20),
                            seated("B", "Khu B", 8, 20),
                            seated("C", "Lầu", 4, 18))),
            new VenueSpec(
                    "cuoi-club",
                    "Cười Club",
                    "TP. Hồ Chí Minh",
                    "Quận 3, TP. Hồ Chí Minh",
                    List.of(seated("A", "Hàng đầu", 3, 14), seated("B", "Khu sau", 6, 14))),
            new VenueSpec(
                    "tang-gac-comedy",
                    "Tầng Gác Comedy",
                    "Hà Nội",
                    "Quận Hoàn Kiếm, Hà Nội",
                    List.of(seated("A", "Hàng đầu", 3, 12), seated("B", "Khu sau", 5, 12))),
            new VenueSpec(
                    "thu-thiem-bo-song",
                    "Công viên bờ sông Thủ Thiêm",
                    "TP. Hồ Chí Minh",
                    "Đường Trần Bạch Đằng, Thủ Thiêm, TP. Thủ Đức, TP. Hồ Chí Minh",
                    List.of(
                            standing("5K", "Cự ly 5 km", 2000),
                            standing("10K", "Cự ly 10 km", 2000),
                            standing("21K", "Cự ly 21 km", 1500))),
            new VenueSpec(
                    "phu-my-hung",
                    "Khu đô thị Phú Mỹ Hưng (Cầu Ánh Sao)",
                    "TP. Hồ Chí Minh",
                    "Đường Tôn Dật Tiên, Quận 7, TP. Hồ Chí Minh",
                    List.of(standing("5K", "Cự ly 5 km", 3000), standing("10K", "Cự ly 10 km", 1500))),
            new VenueSpec(
                    "ho-hoan-kiem",
                    "Phố đi bộ Hồ Hoàn Kiếm",
                    "Hà Nội",
                    "Đường Đinh Tiên Hoàng, Hoàn Kiếm, Hà Nội",
                    List.of(
                            standing("5K", "Cự ly 5 km", 2000),
                            standing("10K", "Cự ly 10 km", 2000),
                            standing("21K", "Cự ly 21 km", 2000),
                            standing("42K", "Cự ly 42 km", 1000))),
            new VenueSpec(
                    "ho-tay",
                    "Hồ Tây",
                    "Hà Nội",
                    "Đường Thanh Niên, Tây Hồ, Hà Nội",
                    List.of(standing("5K", "Cự ly 5 km", 1500), standing("10K", "Cự ly 10 km", 1500))),
            new VenueSpec(
                    "ba-vi",
                    "Vườn Quốc gia Ba Vì",
                    "Hà Nội",
                    "Huyện Ba Vì, Hà Nội",
                    List.of(
                            standing("12K", "Cự ly 12 km", 600),
                            standing("25K", "Cự ly 25 km", 500),
                            standing("42K", "Cự ly 42 km", 300))),
            new VenueSpec(
                    "bien-my-khe",
                    "Bãi biển Mỹ Khê",
                    "Đà Nẵng",
                    "Đường Võ Nguyên Giáp, Sơn Trà, Đà Nẵng",
                    List.of(
                            standing("5K", "Cự ly 5 km", 2000),
                            standing("10K", "Cự ly 10 km", 2000),
                            standing("21K", "Cự ly 21 km", 1500))),
            new VenueSpec(
                    "cong-vien-apec",
                    "Công viên APEC — Cầu Rồng",
                    "Đà Nẵng",
                    "Đường Bạch Đằng, Hải Châu, Đà Nẵng",
                    List.of(standing("5K", "Cự ly 5 km", 2000), standing("10K", "Cự ly 10 km", 1500))));

    static final List<EventSpec> EVENTS = List.of(
            new EventSpec(
                    "dem-dong-sai-gon-live-concert",
                    "ĐÊM ĐÔNG SÀI GÒN — LIVE CONCERT",
                    "Đại nhạc hội cuối năm với 6 nghệ sĩ, sân khấu 360° và màn pháo hoa kết thúc.",
                    """
                    Đêm Đông Sài Gòn trở lại với quy mô lớn nhất từ trước tới nay: sân khấu 360°, hệ thống âm thanh line-array và hơn 3 tiếng biểu diễn liên tục.

                    Line-up: Vũ Anh Khoa · Ngân Hà · Lâm Bảo Trâm · The Mellow Band · rapper K.Lam · DJ Sơn Nguyên.

                    Lịch trình: 16:00 mở cổng check-in · 18:30 DJ set mở màn · 19:30 chương trình chính · 22:45 pháo hoa.

                    Lưu ý: Vé điện tử, xuất trình mã QR tại cổng. Không hoàn, không đổi vé sau khi thanh toán. Trẻ em dưới 8 tuổi không được vào khu đứng. Không mang đồ ăn, nước uống, máy quay chuyên nghiệp vào khu vực sự kiện.

                    Đơn vị tổ chức: Công ty TNHH Giải trí Ánh Dương.""",
                    "nhac-song",
                    "svd-phu-tho",
                    poster("dem-dong-sai-gon-live-concert"),
                    PUBLISHED,
                    List.of(SessionSpec.on(
                            DayOfWeek.SATURDAY,
                            24,
                            19,
                            30,
                            210,
                            45,
                            List.of(
                                    new PriceSpec("SVIP", "SVIP — Fanzone, quà tặng & check-in riêng", 3_500_000),
                                    new PriceSpec("VIP", "VIP", 2_200_000),
                                    new PriceSpec("GA", "GA", 1_200_000),
                                    new PriceSpec("CAT1", "CAT 1 (ghế ngồi)", 950_000),
                                    new PriceSpec("CAT2", "CAT 2 (ghế ngồi)", 650_000))))),
            new EventSpec(
                    "ha-noi-winter-music-festival",
                    "HÀ NỘI WINTER MUSIC FESTIVAL",
                    "Lễ hội âm nhạc mùa đông hai ngày giữa lòng Thủ đô.",
                    """
                    Hai ngày âm nhạc với hơn 12 nghệ sĩ và ban nhạc, khu ẩm thực và khu trải nghiệm của nhà tài trợ.

                    Line-up ngày 1: Hà Linh · Ngọc Minh · ban nhạc Phố Cũ · DJ Mio.

                    Line-up ngày 2: Đức Phúc Anh · Thuỳ Chi Trang · The Pinecones · rapper Hiếu Thủ Đô.

                    Lưu ý: Vé điện tử, xuất trình mã QR tại cổng. Không hoàn, không đổi vé sau khi thanh toán. Trẻ em dưới 8 tuổi không được vào khu đứng. Không mang đồ ăn, nước uống, máy quay chuyên nghiệp vào khu vực sự kiện.

                    Đơn vị tổ chức: Công ty CP Truyền thông Mùa Đông.""",
                    "nhac-song",
                    "svd-hang-day",
                    poster("ha-noi-winter-music-festival"),
                    PUBLISHED,
                    List.of(
                            SessionSpec.on(
                                    DayOfWeek.SATURDAY,
                                    31,
                                    17,
                                    0,
                                    330,
                                    60,
                                    List.of(
                                            new PriceSpec("SVIP", "SVIP — Fanzone 1 ngày", 2_800_000),
                                            new PriceSpec("VIP", "VIP 1 ngày", 1_800_000),
                                            new PriceSpec("GA", "GA 1 ngày", 890_000),
                                            new PriceSpec("CAT1", "CAT 1", 690_000),
                                            new PriceSpec("CAT2", "CAT 2", 490_000))),
                            SessionSpec.on(
                                    DayOfWeek.SUNDAY,
                                    31,
                                    17,
                                    0,
                                    330,
                                    60,
                                    List.of(
                                            new PriceSpec("SVIP", "SVIP — Fanzone 1 ngày", 2_800_000),
                                            new PriceSpec("VIP", "VIP 1 ngày", 1_800_000),
                                            new PriceSpec("GA", "GA 1 ngày", 890_000),
                                            new PriceSpec("CAT1", "CAT 1", 690_000),
                                            new PriceSpec("CAT2", "CAT 2", 490_000))))),
            new EventSpec(
                    "acoustic-night-tinh-ca-khong-ten",
                    "Acoustic Night: Những Bản Tình Ca Không Tên",
                    "Đêm nhạc acoustic trong không gian phòng trà, chỉ guitar, piano và giọng hát.",
                    """
                    Một buổi tối chậm lại với những bản ballad được phối mộc. Không loa lớn, không hiệu ứng — chỉ có âm nhạc và câu chuyện phía sau mỗi ca khúc.

                    Trình diễn: Minh Thư · Gia Huy · guitarist Hoàng Lâm.

                    Giá vé đã gồm 01 thức uống. Bàn được xếp theo thứ tự thanh toán.

                    Đơn vị tổ chức: Phòng trà Không Tên.""",
                    "nhac-song",
                    "phong-tra-khong-ten",
                    poster("acoustic-night-tinh-ca-khong-ten"),
                    PUBLISHED,
                    List.of(
                            SessionSpec.on(
                                    DayOfWeek.FRIDAY,
                                    5,
                                    21,
                                    0,
                                    120,
                                    20,
                                    List.of(
                                            new PriceSpec("VIP", "Bàn VIP sát sân khấu (kèm 01 đồ uống)", 1_200_000),
                                            new PriceSpec("TB", "Bàn thường (kèm 01 đồ uống)", 750_000))),
                            SessionSpec.on(
                                    DayOfWeek.FRIDAY,
                                    12,
                                    21,
                                    0,
                                    120,
                                    20,
                                    List.of(
                                            new PriceSpec("VIP", "Bàn VIP sát sân khấu (kèm 01 đồ uống)", 1_200_000),
                                            new PriceSpec("TB", "Bàn thường (kèm 01 đồ uống)", 750_000))))),
            new EventSpec(
                    "dem-nen-tinh-khuc-trinh-cong-son",
                    "Đêm Nến: Tình Khúc Trịnh Công Sơn",
                    "Những ca khúc bất hủ của nhạc sĩ Trịnh Công Sơn dưới ánh nến, phối cho tứ tấu đàn dây.",
                    """
                    Hơn 1.000 ngọn nến thắp sáng khán phòng Nhà hát Thành phố cho một đêm nhạc Trịnh trọn vẹn: Diễm xưa, Hạ trắng, Một cõi đi về, Cát bụi, Biển nhớ…

                    Trình diễn: ca sĩ Mai Khuê · Hoài Nam · Tứ tấu đàn dây Sông Thu.

                    Thời lượng: 90 phút, không nghỉ giữa giờ. Khán giả vào muộn sẽ chờ tới giữa hai ca khúc.

                    Đơn vị tổ chức: Candle Stage Việt Nam.""",
                    "nhac-song",
                    "nha-hat-tp-hcm",
                    poster("dem-nen-tinh-khuc-trinh-cong-son"),
                    PUBLISHED,
                    List.of(
                            SessionSpec.on(
                                    DayOfWeek.FRIDAY,
                                    8,
                                    20,
                                    0,
                                    90,
                                    30,
                                    List.of(
                                            new PriceSpec("A", "Hạng A — Tầng trệt", 1_500_000),
                                            new PriceSpec("B", "Hạng B — Lầu 1", 1_000_000),
                                            new PriceSpec("C", "Hạng C — Lầu 2", 650_000))),
                            SessionSpec.on(
                                    DayOfWeek.SATURDAY,
                                    8,
                                    20,
                                    0,
                                    90,
                                    30,
                                    List.of(
                                            new PriceSpec("A", "Hạng A — Tầng trệt", 1_500_000),
                                            new PriceSpec("B", "Hạng B — Lầu 1", 1_000_000),
                                            new PriceSpec("C", "Hạng C — Lầu 2", 650_000))))),
            new EventSpec(
                    "piano-concert-giai-dieu-hoat-hinh",
                    "Piano Concert: Giai Điệu Phim Hoạt Hình",
                    "Độc tấu piano những bản nhạc phim hoạt hình Nhật Bản được yêu thích.",
                    """
                    Nghệ sĩ dương cầm Nguyễn Khánh Linh trình diễn các bản soundtrack phim hoạt hình quen thuộc, kèm trình chiếu minh hoạ trên màn hình lớn.

                    Phù hợp cho gia đình và trẻ em từ 6 tuổi.

                    Đơn vị tổ chức: Hanoi Piano Society.""",
                    "nhac-song",
                    "lespace",
                    poster("piano-concert-giai-dieu-hoat-hinh"),
                    PUBLISHED,
                    List.of(
                            SessionSpec.on(
                                    DayOfWeek.SATURDAY,
                                    10,
                                    19,
                                    30,
                                    90,
                                    30,
                                    List.of(new PriceSpec("A", "Vé ngồi tự do theo khu", 450_000))),
                            SessionSpec.on(
                                    DayOfWeek.SUNDAY,
                                    10,
                                    15,
                                    0,
                                    90,
                                    30,
                                    List.of(new PriceSpec("A", "Vé ngồi tự do theo khu", 450_000))))),
            new EventSpec(
                    "ha-noi-indie-showcase-vol-7",
                    "Hà Nội Indie Showcase Vol.7",
                    "Bốn ban nhạc indie trẻ, một đêm live không phân hạng ghế.",
                    """
                    Showcase định kỳ dành cho cộng đồng nhạc indie Hà Nội. Vol.7 gồm: Ngõ Nhỏ · Mù Sương · Gió Lạ · Chiều Thứ Bảy.

                    Cửa mở 19:00, ban nhạc đầu lên sân khấu lúc 20:00.

                    Khán giả từ 16 tuổi. Có quầy bar tại chỗ.

                    Đơn vị tổ chức: Kho Âm Thanh Live House.""",
                    "nhac-song",
                    "kho-am-thanh",
                    poster("ha-noi-indie-showcase-vol-7"),
                    PUBLISHED,
                    List.of(SessionSpec.on(
                            DayOfWeek.SATURDAY,
                            6,
                            20,
                            0,
                            180,
                            21,
                            List.of(
                                    new PriceSpec("GA", "Early Bird — Vé đứng", 250_000),
                                    new PriceSpec("BAN", "Ban công (có ghế)", 380_000))))),
            new EventSpec(
                    "saigon-rap-night-underground-rising",
                    "Saigon Rap Night: Underground Rising",
                    "Đêm rap & hip-hop với 8 rapper underground và màn battle freestyle.",
                    """
                    Sân khấu dành cho thế hệ rapper mới của Sài Gòn: 8 tiết mục, 1 vòng battle freestyle và DJ set kết thúc.

                    Line-up: Lửa Đô Thị · Song Tử · Kẻ Lữ Hành · MC Gió · beatboxer Echo · DJ Tide.

                    Lưu ý: Vé điện tử, xuất trình mã QR tại cổng. Không hoàn, không đổi vé sau khi thanh toán. Trẻ em dưới 8 tuổi không được vào khu đứng. Không mang đồ ăn, nước uống, máy quay chuyên nghiệp vào khu vực sự kiện.

                    Đơn vị tổ chức: Underground Collective.""",
                    "nhac-song",
                    "nha-van-hoa-thanh-nien",
                    poster("saigon-rap-night-underground-rising"),
                    PUBLISHED,
                    List.of(SessionSpec.on(
                            DayOfWeek.SATURDAY,
                            13,
                            19,
                            0,
                            240,
                            30,
                            List.of(
                                    new PriceSpec("GA", "GA — Vé đứng sát sân khấu", 450_000),
                                    new PriceSpec("A", "Khán đài (ghế ngồi)", 320_000))))),
            new EventSpec(
                    "da-nang-summer-beach-festival",
                    "Đà Nẵng Summer Beach Festival",
                    "Hai đêm nhạc bên bờ biển với DJ quốc tế và các nghệ sĩ Việt.",
                    """
                    Sân khấu dựng ngay trên bãi biển, mở cửa từ hoàng hôn tới nửa đêm.

                    Line-up: Khánh Đan · Hoàng Nam · DJ Nova · DJ Kairo · Lumen.

                    Khu VIP có lounge, ghế ngồi và quầy bar riêng. Khán giả từ 18 tuổi.

                    Đơn vị tổ chức: Công ty TNHH Sự kiện Biển Xanh.""",
                    "nhac-song",
                    "cong-vien-bien-dong",
                    poster("da-nang-summer-beach-festival"),
                    PUBLISHED,
                    List.of(
                            SessionSpec.on(
                                    DayOfWeek.SATURDAY,
                                    38,
                                    17,
                                    0,
                                    360,
                                    60,
                                    List.of(
                                            new PriceSpec("VIP", "VIP Lounge (1 đêm)", 1_500_000),
                                            new PriceSpec("GA", "GA (1 đêm)", 600_000))),
                            SessionSpec.on(
                                    DayOfWeek.SUNDAY,
                                    38,
                                    17,
                                    0,
                                    360,
                                    60,
                                    List.of(
                                            new PriceSpec("VIP", "VIP Lounge (1 đêm)", 1_500_000),
                                            new PriceSpec("GA", "GA (1 đêm)", 600_000))))),
            new EventSpec(
                    "hoa-nhac-jazz-swing-nha-hat-lon",
                    "Hoà Nhạc Jazz & Swing",
                    "Big band 16 nhạc công tái hiện thời hoàng kim của swing.",
                    """
                    Big band Thăng Long Swing cùng ca sĩ khách mời Diễm Hằng mang tới các bản jazz standard kinh điển và những ca khúc Việt phối theo phong cách swing.

                    Trang phục khuyến khích: lịch sự.

                    Đơn vị tổ chức: Thăng Long Arts.""",
                    "nhac-song",
                    "nha-hat-lon",
                    poster("hoa-nhac-jazz-swing-nha-hat-lon"),
                    PUBLISHED,
                    List.of(SessionSpec.on(
                            DayOfWeek.SATURDAY,
                            17,
                            20,
                            0,
                            120,
                            40,
                            List.of(
                                    new PriceSpec("A", "Hạng A — Tầng 1", 1_200_000),
                                    new PriceSpec("B", "Hạng B — Tầng 2", 850_000),
                                    new PriceSpec("C", "Hạng C — Ban công", 500_000))))),
            new EventSpec(
                    "hoa-nhac-chao-nam-moi",
                    "Hoà Nhạc Chào Năm Mới",
                    "Dàn nhạc giao hưởng trẻ Ánh Dương với các tác phẩm Strauss, Tchaikovsky và nhạc phim.",
                    """
                    Chương trình hoà nhạc truyền thống mừng năm mới: các điệu valse của Strauss, trích đoạn Kẹp hạt dẻ và liên khúc nhạc phim.

                    Chỉ huy: Lê Minh Châu. Độc tấu violin: Vũ Hoàng Long.

                    Đơn vị tổ chức: Dàn nhạc Giao hưởng Trẻ Ánh Dương.""",
                    "nhac-song",
                    "nha-hat-ben-thanh",
                    poster("hoa-nhac-chao-nam-moi"),
                    PUBLISHED,
                    List.of(SessionSpec.on(
                            DayOfWeek.SUNDAY,
                            26,
                            19,
                            30,
                            120,
                            40,
                            List.of(
                                    new PriceSpec("A", "Khu chính", 900_000),
                                    new PriceSpec("B", "Khu sau", 550_000))))),
            new EventSpec(
                    "da-lat-highland-music-festival",
                    "Đà Lạt Highland Music Festival",
                    "Lễ hội âm nhạc ngoài trời hai ngày trên cao nguyên Lâm Viên.",
                    """
                    12 nghệ sĩ và ban nhạc, khu cắm trại, chợ phiên đồ handmade và khu ẩm thực địa phương.

                    Line-up: Đồi Thông Xanh · Ngân Hà · The Wanderers · Tiệm Mưa · DJ Pulse.

                    Nhiệt độ buổi tối 12–15°C, mang theo áo ấm.

                    Đơn vị tổ chức: Highland Events.""",
                    "nhac-song",
                    "quang-truong-lam-vien",
                    poster("da-lat-highland-music-festival"),
                    PUBLISHED,
                    List.of(
                            SessionSpec.on(
                                    DayOfWeek.SATURDAY,
                                    45,
                                    15,
                                    0,
                                    420,
                                    60,
                                    List.of(
                                            new PriceSpec("VIP", "VIP 1 ngày (khu ngồi & đồ uống)", 1_400_000),
                                            new PriceSpec("GA", "GA 1 ngày", 550_000))),
                            SessionSpec.on(
                                    DayOfWeek.SUNDAY,
                                    45,
                                    15,
                                    0,
                                    420,
                                    60,
                                    List.of(
                                            new PriceSpec("VIP", "VIP 1 ngày (khu ngồi & đồ uống)", 1_400_000),
                                            new PriceSpec("GA", "GA 1 ngày", 550_000))))),
            new EventSpec(
                    "mini-concert-ve-nha",
                    "Mini Concert “Về Nhà” — Ban nhạc Chiều Thứ Bảy",
                    "Mini concert ra mắt album thứ hai, kèm giao lưu và ký tặng.",
                    """
                    Ban nhạc Chiều Thứ Bảy trình diễn trọn vẹn 10 ca khúc trong album “Về Nhà”.

                    Sau chương trình: giao lưu, ký tặng album cho khán giả hạng A.

                    Đơn vị tổ chức: Chiều Thứ Bảy Music.""",
                    "nhac-song",
                    "nha-hat-ben-thanh",
                    poster("mini-concert-ve-nha"),
                    PUBLISHED,
                    List.of(SessionSpec.on(
                            DayOfWeek.SATURDAY,
                            20,
                            20,
                            0,
                            120,
                            30,
                            List.of(
                                    new PriceSpec("A", "Hạng A — kèm album có chữ ký", 950_000),
                                    new PriceSpec("B", "Hạng B", 550_000))))),
            new EventSpec(
                    "bolero-chuyen-tinh-mua-mua-hai-phong",
                    "Đêm Nhạc Bolero: Chuyện Tình Mùa Mưa",
                    "Những tình khúc bolero quen thuộc qua giọng hát của các nghệ sĩ gạo cội.",
                    """
                    Đêm nhạc bolero với dàn nhạc sống 12 nhạc công.

                    Trình diễn: Thanh Tâm · Hữu Phước · Kim Loan.

                    Đơn vị tổ chức: Công ty TNHH Nghệ thuật Cảng Xanh.""",
                    "nhac-song",
                    "cung-viet-tiep",
                    poster("bolero-chuyen-tinh-mua-mua-hai-phong"),
                    PUBLISHED,
                    List.of(SessionSpec.on(
                            DayOfWeek.SATURDAY,
                            15,
                            20,
                            0,
                            150,
                            30,
                            List.of(
                                    new PriceSpec("A", "Khu chính", 650_000),
                                    new PriceSpec("B", "Ban công", 420_000))))),
            new EventSpec(
                    "live-concert-10-nam-mot-hanh-trinh",
                    "Live Concert: 10 Năm Một Hành Trình",
                    "Concert kỷ niệm 10 năm ca hát của ca sĩ Ngân Hà.",
                    """
                    Mười năm, ba album và hàng trăm sân khấu — được kể lại qua 25 ca khúc trong một đêm.

                    Khách mời: Vũ Anh Khoa · The Mellow Band · dàn hợp xướng Hồng Hà.

                    Lưu ý: Vé điện tử, xuất trình mã QR tại cổng. Không hoàn, không đổi vé sau khi thanh toán. Trẻ em dưới 8 tuổi không được vào khu đứng. Không mang đồ ăn, nước uống, máy quay chuyên nghiệp vào khu vực sự kiện.

                    Đơn vị tổ chức: Ngân Hà Entertainment.""",
                    "nhac-song",
                    "svd-hang-day",
                    poster("live-concert-10-nam-mot-hanh-trinh"),
                    PUBLISHED,
                    List.of(SessionSpec.on(
                            DayOfWeek.SATURDAY,
                            52,
                            19,
                            30,
                            200,
                            60,
                            List.of(
                                    new PriceSpec("SVIP", "SVIP — Fanzone & photocard", 3_000_000),
                                    new PriceSpec("VIP", "VIP", 1_900_000),
                                    new PriceSpec("GA", "GA", 990_000),
                                    new PriceSpec("CAT1", "CAT 1", 790_000),
                                    new PriceSpec("CAT2", "CAT 2", 550_000))))),
            new EventSpec(
                    "acoustic-rooftop-song-han",
                    "Acoustic Rooftop Đà Nẵng",
                    "Nhạc acoustic trên sân thượng, nhìn ra sông Hàn và cầu Rồng.",
                    """
                    Một buổi tối hoàng hôn với nhạc acoustic và view sông Hàn.

                    Trình diễn: Phương Linh · Trung Hiếu.

                    Giá vé gồm 01 đồ uống. Chương trình có thể dời lịch nếu mưa lớn.

                    Đơn vị tổ chức: Sky Lounge Sông Hàn.""",
                    "nhac-song",
                    "sky-lounge-song-han",
                    poster("acoustic-rooftop-song-han"),
                    PUBLISHED,
                    List.of(SessionSpec.on(
                            DayOfWeek.SATURDAY,
                            9,
                            19,
                            30,
                            120,
                            20,
                            List.of(
                                    new PriceSpec("VIP", "Bàn sát sân khấu (kèm đồ uống)", 650_000),
                                    new PriceSpec("STD", "Ghế thường (kèm đồ uống)", 380_000))))),
            new EventSpec(
                    "workshop-chatbot-ai-llm-rag",
                    "Workshop: Xây Dựng Chatbot AI Với LLM & RAG",
                    "Thực hành dựng chatbot hỏi đáp trên tài liệu riêng bằng LLM mã nguồn mở.",
                    """
                    Workshop 4 tiếng, cầm tay chỉ việc: chạy LLM trên máy, nhúng tài liệu vào vector database, dựng pipeline RAG và gắn giao diện chat.

                    Diễn giả: Trần Đức Thắng — Senior AI Engineer, 8 năm kinh nghiệm.

                    Yêu cầu: biết Python cơ bản.

                    Mang theo laptop đã sạc đầy. Vé đã bao gồm tài liệu, tea-break và chứng nhận tham dự. Không hoàn vé; được chuyển nhượng cho người khác trước giờ bắt đầu 24 tiếng.

                    Đơn vị tổ chức: AI Builders Community.""",
                    "hoi-thao",
                    "the-hub-q1",
                    poster("workshop-chatbot-ai-llm-rag"),
                    PUBLISHED,
                    List.of(SessionSpec.on(
                            DayOfWeek.SATURDAY,
                            7,
                            9,
                            0,
                            240,
                            25,
                            List.of(
                                    new PriceSpec("VIP", "Hàng đầu — kèm 30 phút mentoring 1-1", 990_000),
                                    new PriceSpec("STD", "Vé tham dự", 590_000))))),
            new EventSpec(
                    "tech-talk-kien-truc-microservices",
                    "Tech Talk: Kiến Trúc Microservices Cho Hệ Thống Lớn",
                    "Bài học thực tế khi tách monolith thành microservices.",
                    """
                    Hai diễn giả chia sẻ hành trình chuyển đổi kiến trúc của một nền tảng thương mại điện tử: event-driven, outbox pattern, saga và quan sát hệ thống.

                    Diễn giả: Đặng Minh Quân (Tech Lead) · Vũ Thị Hồng (Platform Engineer).

                    Có phần hỏi đáp và networking sau chương trình.

                    Đơn vị tổ chức: Hanoi Backend Meetup.""",
                    "hoi-thao",
                    "tech-space-cau-giay",
                    poster("tech-talk-kien-truc-microservices"),
                    PUBLISHED,
                    List.of(SessionSpec.on(
                            DayOfWeek.WEDNESDAY,
                            9,
                            18,
                            30,
                            150,
                            20,
                            List.of(
                                    new PriceSpec("VIP", "Hàng đầu", 199_000),
                                    new PriceSpec("STD", "Vé tham dự", 99_000))))),
            new EventSpec(
                    "workshop-ui-ux-figma",
                    "Workshop UI/UX: Thiết Kế App Với Figma Từ Con Số 0",
                    "Từ wireframe tới prototype hoàn chỉnh trong một buổi sáng.",
                    """
                    Học viên tự tay thiết kế một ứng dụng đặt đồ ăn: nghiên cứu người dùng, wireframe, design system và prototype.

                    Mentor: Trịnh Mai Phương — Product Designer.

                    Mang theo laptop đã sạc đầy. Vé đã bao gồm tài liệu, tea-break và chứng nhận tham dự. Không hoàn vé; được chuyển nhượng cho người khác trước giờ bắt đầu 24 tiếng.

                    Đơn vị tổ chức: Design Lab Sài Gòn.""",
                    "hoi-thao",
                    "the-hub-q1",
                    poster("workshop-ui-ux-figma"),
                    PUBLISHED,
                    List.of(
                            SessionSpec.on(
                                    DayOfWeek.SUNDAY,
                                    14,
                                    9,
                                    0,
                                    210,
                                    25,
                                    List.of(
                                            new PriceSpec("VIP", "Hàng đầu — kèm review portfolio", 750_000),
                                            new PriceSpec("STD", "Vé tham dự", 450_000))),
                            SessionSpec.on(
                                    DayOfWeek.SUNDAY,
                                    21,
                                    9,
                                    0,
                                    210,
                                    25,
                                    List.of(
                                            new PriceSpec("VIP", "Hàng đầu — kèm review portfolio", 750_000),
                                            new PriceSpec("STD", "Vé tham dự", 450_000))))),
            new EventSpec(
                    "data-analytics-bootcamp-python-power-bi",
                    "Data Analytics Bootcamp: Python & Power BI",
                    "Một ngày học phân tích dữ liệu bán hàng từ A tới Z.",
                    """
                    Làm sạch dữ liệu với pandas, trực quan hoá và dựng dashboard Power BI trên bộ dữ liệu bán lẻ thật.

                    Giảng viên: ThS. Trần Bích Ngọc.

                    Mang theo laptop đã sạc đầy. Vé đã bao gồm tài liệu, tea-break và chứng nhận tham dự. Không hoàn vé; được chuyển nhượng cho người khác trước giờ bắt đầu 24 tiếng.

                    Đơn vị tổ chức: Data Hub Việt Nam.""",
                    "hoi-thao",
                    "tech-space-cau-giay",
                    poster("data-analytics-bootcamp-python-power-bi"),
                    PUBLISHED,
                    List.of(SessionSpec.on(
                            DayOfWeek.SATURDAY,
                            16,
                            8,
                            30,
                            480,
                            30,
                            List.of(
                                    new PriceSpec("VIP", "Hàng đầu — kèm bộ dữ liệu & slide", 1_290_000),
                                    new PriceSpec("STD", "Vé tham dự", 890_000))))),
            new EventSpec(
                    "hackathon-24h-ai-for-good",
                    "Hackathon 24H: AI For Good",
                    "24 giờ xây sản phẩm AI giải bài toán cộng đồng. Tổng giải thưởng 100 triệu đồng.",
                    """
                    Đội 3–5 người, 24 giờ liên tục. Chủ đề: giáo dục, y tế, môi trường.

                    Ban giám khảo gồm chuyên gia AI và nhà đầu tư. Vé đã gồm ăn uống trong 24 giờ.

                    Đơn vị tổ chức: Không gian Khởi nghiệp Sông Hàn.""",
                    "hoi-thao",
                    "song-han-startup-space",
                    poster("hackathon-24h-ai-for-good"),
                    PUBLISHED,
                    List.of(SessionSpec.on(
                            DayOfWeek.SATURDAY,
                            28,
                            8,
                            0,
                            1440,
                            40,
                            List.of(
                                    new PriceSpec("VIP", "Vé đội trưởng", 300_000),
                                    new PriceSpec("STD", "Vé thành viên", 200_000))))),
            new EventSpec(
                    "cloud-devops-summit-ha-noi",
                    "Cloud & DevOps Summit Hà Nội",
                    "Hội nghị một ngày về cloud, Kubernetes và văn hoá DevOps.",
                    """
                    12 phiên chia sẻ, 2 workshop thực hành và khu triển lãm của các nhà cung cấp cloud.

                    Diễn giả: Nguyễn Tiến Đạt · Lê Quang Huy · Phạm Quốc Việt và 9 khách mời.

                    Vé VIP gồm bữa trưa, khu networking riêng và slide của mọi phiên.

                    Đơn vị tổ chức: Vietnam Cloud Community.""",
                    "hoi-thao",
                    "trung-tam-hoi-nghi",
                    poster("cloud-devops-summit-ha-noi"),
                    PUBLISHED,
                    List.of(SessionSpec.on(
                            DayOfWeek.THURSDAY,
                            35,
                            8,
                            0,
                            540,
                            60,
                            List.of(
                                    new PriceSpec("VIP", "VIP — kèm bữa trưa & networking", 1_800_000),
                                    new PriceSpec("STD", "Vé tham dự", 900_000))))),
            new EventSpec(
                    "ai-summit-ai-tao-sinh-doanh-nghiep",
                    "AI Summit: Ứng Dụng AI Tạo Sinh Trong Doanh Nghiệp",
                    "Hội nghị AI lớn nhất phía Nam dành cho lãnh đạo và đội ngũ công nghệ.",
                    """
                    Các phiên chia sẻ về triển khai AI tạo sinh trong ngân hàng, bán lẻ và chăm sóc khách hàng.

                    Diễn giả: TS. Nguyễn Văn Khoa · Lê Thị Minh Anh · Trần Hoàng Phúc.

                    Đơn vị tổ chức: Saigon Tech Forum.""",
                    "hoi-thao",
                    "secc",
                    poster("ai-summit-ai-tao-sinh-doanh-nghiep"),
                    PUBLISHED,
                    List.of(SessionSpec.on(
                            DayOfWeek.FRIDAY,
                            42,
                            8,
                            0,
                            480,
                            60,
                            List.of(
                                    new PriceSpec("VIP", "VIP — hàng ghế đầu & gala dinner", 3_500_000),
                                    new PriceSpec("STD", "Vé tham dự", 1_500_000))))),
            new EventSpec(
                    "workshop-prompt-engineering-van-phong",
                    "Workshop Prompt Engineering Cho Dân Văn Phòng",
                    "Dùng AI để viết email, báo cáo và xử lý Excel nhanh gấp đôi.",
                    """
                    Thực hành trên các tình huống công việc thật: tóm tắt tài liệu, soạn email, viết công thức Excel, lập kế hoạch.

                    Không cần biết lập trình.

                    Mang theo laptop đã sạc đầy. Vé đã bao gồm tài liệu, tea-break và chứng nhận tham dự. Không hoàn vé; được chuyển nhượng cho người khác trước giờ bắt đầu 24 tiếng.

                    Đơn vị tổ chức: Office Skills Academy.""",
                    "hoi-thao",
                    "tech-space-cau-giay",
                    poster("workshop-prompt-engineering-van-phong"),
                    PUBLISHED,
                    List.of(SessionSpec.on(
                            DayOfWeek.SATURDAY,
                            11,
                            14,
                            0,
                            180,
                            20,
                            List.of(
                                    new PriceSpec("VIP", "Hàng đầu", 590_000),
                                    new PriceSpec("STD", "Vé tham dự", 390_000))))),
            new EventSpec(
                    "mobile-dev-day-flutter-react-native",
                    "Mobile Dev Day: Flutter & React Native",
                    "So găng hai framework đa nền tảng qua demo trực tiếp.",
                    """
                    Hai đội dựng cùng một ứng dụng trong 2 tiếng bằng Flutter và React Native, khán giả chấm điểm.

                    Diễn giả: Hoàng Duy · Nguyễn Hoàng Yến.

                    Mang theo laptop đã sạc đầy. Vé đã bao gồm tài liệu, tea-break và chứng nhận tham dự. Không hoàn vé; được chuyển nhượng cho người khác trước giờ bắt đầu 24 tiếng.

                    Đơn vị tổ chức: Đà Nẵng Mobile Developers.""",
                    "hoi-thao",
                    "song-han-startup-space",
                    poster("mobile-dev-day-flutter-react-native"),
                    PUBLISHED,
                    List.of(SessionSpec.on(
                            DayOfWeek.SATURDAY,
                            19,
                            9,
                            0,
                            240,
                            25,
                            List.of(
                                    new PriceSpec("VIP", "Hàng đầu", 450_000),
                                    new PriceSpec("STD", "Vé tham dự", 250_000))))),
            new EventSpec(
                    "workshop-an-ninh-mang-ctf",
                    "Workshop An Ninh Mạng: Thực Hành CTF Cho Người Mới",
                    "Học tấn công và phòng thủ web qua bài thi Capture The Flag.",
                    """
                    Làm quen với các lỗ hổng web phổ biến (OWASP Top 10) và thi CTF mini theo đội.

                    Mentor: Trần Đức Thắng · Nguyễn Ngọc Ánh.

                    Mang theo laptop đã sạc đầy. Vé đã bao gồm tài liệu, tea-break và chứng nhận tham dự. Không hoàn vé; được chuyển nhượng cho người khác trước giờ bắt đầu 24 tiếng.

                    Đơn vị tổ chức: SecLab Sài Gòn.""",
                    "hoi-thao",
                    "the-hub-q1",
                    poster("workshop-an-ninh-mang-ctf"),
                    PUBLISHED,
                    List.of(SessionSpec.on(
                            DayOfWeek.SATURDAY,
                            23,
                            13,
                            30,
                            240,
                            25,
                            List.of(
                                    new PriceSpec("VIP", "Hàng đầu", 690_000),
                                    new PriceSpec("STD", "Vé tham dự", 490_000))))),
            new EventSpec(
                    "startup-pitching-night-da-nang",
                    "Startup Pitching Night Đà Nẵng",
                    "8 startup gọi vốn trước hội đồng nhà đầu tư thiên thần.",
                    """
                    Mỗi startup có 5 phút pitching và 5 phút hỏi đáp. Khán giả bình chọn giải “Startup được yêu thích”.

                    Networking cùng nhà đầu tư sau chương trình.

                    Đơn vị tổ chức: Không gian Khởi nghiệp Sông Hàn.""",
                    "hoi-thao",
                    "song-han-startup-space",
                    poster("startup-pitching-night-da-nang"),
                    PUBLISHED,
                    List.of(SessionSpec.on(
                            DayOfWeek.THURSDAY,
                            12,
                            18,
                            30,
                            180,
                            20,
                            List.of(
                                    new PriceSpec("VIP", "Hàng đầu — networking với nhà đầu tư", 350_000),
                                    new PriceSpec("STD", "Vé tham dự", 150_000))))),
            new EventSpec(
                    "saigon-riverside-night-run",
                    "Saigon Riverside Night Run",
                    "Chạy đêm dọc bờ sông Sài Gòn, ngắm toàn cảnh thành phố lên đèn.",
                    """
                    Cung đường chạy đêm dọc bờ sông Thủ Thiêm, đi qua cầu Ba Son và trở về công viên.

                    Giờ xuất phát: 21K lúc 18:30 · 10K lúc 19:15 · 5K lúc 19:45.

                    Vé bao gồm: áo đấu, số đeo (BIB) gắn chip tính giờ, huy chương hoàn thành, nước uống và y tế trên đường chạy. Nhận BIB tại khu Expo trước ngày chạy 1–2 ngày, mang theo CCCD. Vận động viên tự chịu trách nhiệm về sức khoẻ; khuyến khích khám sức khoẻ trước khi tham gia cự ly 21 km trở lên.

                    Đơn vị tổ chức: Saigon Runners Club.""",
                    "the-thao",
                    "thu-thiem-bo-song",
                    poster("saigon-riverside-night-run"),
                    PUBLISHED,
                    List.of(SessionSpec.on(
                            DayOfWeek.SATURDAY,
                            33,
                            18,
                            30,
                            240,
                            75,
                            List.of(
                                    new PriceSpec("5K", "5 km", 390_000),
                                    new PriceSpec("10K", "10 km", 490_000),
                                    new PriceSpec("21K", "21 km (Half Marathon)", 690_000))))),
            new EventSpec(
                    "hanoi-lakeside-marathon",
                    "Hanoi Lakeside Marathon",
                    "Giải marathon quanh hồ Hoàn Kiếm và phố cổ, 4 cự ly.",
                    """
                    Cung đường đi qua hồ Hoàn Kiếm, Nhà hát Lớn, phố cổ và đường Thanh Niên.

                    Giờ xuất phát: 42K lúc 04:30 · 21K lúc 05:00 · 10K lúc 05:45 · 5K lúc 06:15.

                    Giới hạn thời gian: 42K — 6 giờ, 21K — 3 giờ 30.

                    Vé bao gồm: áo đấu, số đeo (BIB) gắn chip tính giờ, huy chương hoàn thành, nước uống và y tế trên đường chạy. Nhận BIB tại khu Expo trước ngày chạy 1–2 ngày, mang theo CCCD. Vận động viên tự chịu trách nhiệm về sức khoẻ; khuyến khích khám sức khoẻ trước khi tham gia cự ly 21 km trở lên.

                    Đơn vị tổ chức: Hanoi Running Association.""",
                    "the-thao",
                    "ho-hoan-kiem",
                    poster("hanoi-lakeside-marathon"),
                    PUBLISHED,
                    List.of(SessionSpec.on(
                            DayOfWeek.SUNDAY,
                            56,
                            4,
                            30,
                            360,
                            90,
                            List.of(
                                    new PriceSpec("5K", "5 km", 450_000),
                                    new PriceSpec("10K", "10 km", 590_000),
                                    new PriceSpec("21K", "21 km", 790_000),
                                    new PriceSpec("42K", "42 km (Full Marathon)", 990_000))))),
            new EventSpec(
                    "da-nang-coastal-half-marathon",
                    "Đà Nẵng Coastal Half Marathon",
                    "Chạy dọc bờ biển Mỹ Khê lúc bình minh.",
                    """
                    Cung đường bằng phẳng ven biển, phù hợp để chạy thành tích cá nhân.

                    Giờ xuất phát: 21K lúc 05:00 · 10K lúc 05:30 · 5K lúc 06:00.

                    Vé bao gồm: áo đấu, số đeo (BIB) gắn chip tính giờ, huy chương hoàn thành, nước uống và y tế trên đường chạy. Nhận BIB tại khu Expo trước ngày chạy 1–2 ngày, mang theo CCCD. Vận động viên tự chịu trách nhiệm về sức khoẻ; khuyến khích khám sức khoẻ trước khi tham gia cự ly 21 km trở lên.

                    Đơn vị tổ chức: Đà Nẵng Runners.""",
                    "the-thao",
                    "bien-my-khe",
                    poster("da-nang-coastal-half-marathon"),
                    PUBLISHED,
                    List.of(SessionSpec.on(
                            DayOfWeek.SUNDAY,
                            40,
                            5,
                            0,
                            240,
                            75,
                            List.of(
                                    new PriceSpec("5K", "5 km", 350_000),
                                    new PriceSpec("10K", "10 km", 450_000),
                                    new PriceSpec("21K", "21 km", 650_000))))),
            new EventSpec(
                    "color-fun-run-phu-my-hung",
                    "Color Fun Run 5K Phú Mỹ Hưng",
                    "Chạy vui 5K giữa những trận mưa bột màu — dành cho cả gia đình.",
                    """
                    Không tính giờ, không áp lực thành tích. Mỗi km là một trạm bột màu.

                    Vé gồm áo trắng, kính bảo hộ, túi bột màu và huy chương.

                    Trẻ em dưới 12 tuổi cần đi cùng người lớn.

                    Đơn vị tổ chức: Fun Run Việt Nam.""",
                    "the-thao",
                    "phu-my-hung",
                    poster("color-fun-run-phu-my-hung"),
                    PUBLISHED,
                    List.of(SessionSpec.on(
                            DayOfWeek.SUNDAY,
                            18,
                            6,
                            0,
                            180,
                            45,
                            List.of(
                                    new PriceSpec("5K", "5 km Fun Run", 299_000),
                                    new PriceSpec("10K", "10 km", 399_000))))),
            new EventSpec(
                    "ba-vi-jungle-trail",
                    "Ba Vì Jungle Trail",
                    "Giải chạy địa hình xuyên rừng quốc gia Ba Vì.",
                    """
                    Đường mòn rừng, dốc đá và suối. Tổng độ cao tích luỹ cự ly 42K: 2.400 m.

                    Bắt buộc mang theo: túi nước 1 lít, còi, áo gió, điện thoại. Cự ly 42K yêu cầu đã hoàn thành một giải trail 25K.

                    Vé bao gồm: áo đấu, số đeo (BIB) gắn chip tính giờ, huy chương hoàn thành, nước uống và y tế trên đường chạy. Nhận BIB tại khu Expo trước ngày chạy 1–2 ngày, mang theo CCCD. Vận động viên tự chịu trách nhiệm về sức khoẻ; khuyến khích khám sức khoẻ trước khi tham gia cự ly 21 km trở lên.

                    Đơn vị tổ chức: Trail Việt Nam.""",
                    "the-thao",
                    "ba-vi",
                    poster("ba-vi-jungle-trail"),
                    PUBLISHED,
                    List.of(SessionSpec.on(
                            DayOfWeek.SATURDAY,
                            63,
                            5,
                            0,
                            600,
                            90,
                            List.of(
                                    new PriceSpec("12K", "12 km", 750_000),
                                    new PriceSpec("25K", "25 km", 1_150_000),
                                    new PriceSpec("42K", "42 km", 1_650_000))))),
            new EventSpec(
                    "ho-tay-sunrise-run",
                    "Hồ Tây Sunrise Run 10K",
                    "Chạy quanh Hồ Tây đón bình minh, cung đường phẳng và mát.",
                    """
                    Xuất phát từ đường Thanh Niên, vòng quanh Hồ Tây.

                    Giờ xuất phát: 10K lúc 05:30 · 5K lúc 06:00.

                    Vé bao gồm: áo đấu, số đeo (BIB) gắn chip tính giờ, huy chương hoàn thành, nước uống và y tế trên đường chạy. Nhận BIB tại khu Expo trước ngày chạy 1–2 ngày, mang theo CCCD. Vận động viên tự chịu trách nhiệm về sức khoẻ; khuyến khích khám sức khoẻ trước khi tham gia cự ly 21 km trở lên.

                    Đơn vị tổ chức: Tây Hồ Runners.""",
                    "the-thao",
                    "ho-tay",
                    poster("ho-tay-sunrise-run"),
                    PUBLISHED,
                    List.of(SessionSpec.on(
                            DayOfWeek.SUNDAY,
                            25,
                            5,
                            30,
                            150,
                            45,
                            List.of(new PriceSpec("5K", "5 km", 290_000), new PriceSpec("10K", "10 km", 390_000))))),
            new EventSpec(
                    "run-for-kids-chay-gay-quy-hoc-bong",
                    "Run For Kids — Chạy Gây Quỹ Học Bổng",
                    "Mỗi vé đóng góp 100.000đ vào quỹ học bổng cho học sinh vùng cao.",
                    """
                    Giải chạy cộng đồng, toàn bộ lợi nhuận dành cho quỹ học bổng.

                    Giờ xuất phát: 10K lúc 06:00 · 5K lúc 06:30.

                    Vé bao gồm: áo đấu, số đeo (BIB) gắn chip tính giờ, huy chương hoàn thành, nước uống và y tế trên đường chạy. Nhận BIB tại khu Expo trước ngày chạy 1–2 ngày, mang theo CCCD. Vận động viên tự chịu trách nhiệm về sức khoẻ; khuyến khích khám sức khoẻ trước khi tham gia cự ly 21 km trở lên.

                    Đơn vị tổ chức: Quỹ Ước Mơ Xanh.""",
                    "the-thao",
                    "thu-thiem-bo-song",
                    poster("run-for-kids-chay-gay-quy-hoc-bong"),
                    PUBLISHED,
                    List.of(SessionSpec.on(
                            DayOfWeek.SUNDAY,
                            47,
                            6,
                            0,
                            180,
                            60,
                            List.of(new PriceSpec("5K", "5 km", 250_000), new PriceSpec("10K", "10 km", 350_000))))),
            new EventSpec(
                    "da-nang-dragon-bridge-night-run",
                    "Đà Nẵng Night Run — Cầu Rồng",
                    "Chạy đêm qua cầu Rồng và bờ sông Hàn.",
                    """
                    Cung đường chạy qua cầu Rồng, cầu Tình Yêu và bờ đông sông Hàn.

                    Giờ xuất phát: 10K lúc 19:00 · 5K lúc 19:30.

                    Vé bao gồm: áo đấu, số đeo (BIB) gắn chip tính giờ, huy chương hoàn thành, nước uống và y tế trên đường chạy. Nhận BIB tại khu Expo trước ngày chạy 1–2 ngày, mang theo CCCD. Vận động viên tự chịu trách nhiệm về sức khoẻ; khuyến khích khám sức khoẻ trước khi tham gia cự ly 21 km trở lên.

                    Đơn vị tổ chức: Đà Nẵng Runners.""",
                    "the-thao",
                    "cong-vien-apec",
                    poster("da-nang-dragon-bridge-night-run"),
                    PUBLISHED,
                    List.of(SessionSpec.on(
                            DayOfWeek.SATURDAY,
                            54,
                            19,
                            0,
                            180,
                            60,
                            List.of(new PriceSpec("5K", "5 km", 320_000), new PriceSpec("10K", "10 km", 420_000))))),
            new EventSpec(
                    "stand-up-comedy-chuyen-nguoi-di-lam",
                    "Stand-up Comedy: Chuyện Người Đi Làm",
                    "90 phút hài độc thoại về deadline, sếp, đồng nghiệp và lương tháng.",
                    """
                    Ba diễn viên hài độc thoại kể chuyện công sở bằng những trải nghiệm có thật (và hơi phóng đại).

                    Diễn viên: Quang Tèo Trẻ · Minh Khôi · Thuỳ Linh.

                    Chương trình dành cho khán giả từ 16 tuổi, có sử dụng ngôn từ người lớn. Vui lòng có mặt trước 20 phút; vào muộn sẽ được xếp chỗ sau khi tiết mục đang diễn kết thúc.

                    Đơn vị tổ chức: Cười Club.""",
                    "san-khau",
                    "cuoi-club",
                    poster("stand-up-comedy-chuyen-nguoi-di-lam"),
                    PUBLISHED,
                    List.of(
                            SessionSpec.on(
                                    DayOfWeek.FRIDAY,
                                    4,
                                    20,
                                    0,
                                    90,
                                    14,
                                    List.of(
                                            new PriceSpec("A", "Hàng đầu", 350_000),
                                            new PriceSpec("B", "Khu sau", 250_000))),
                            SessionSpec.on(
                                    DayOfWeek.SATURDAY,
                                    4,
                                    20,
                                    0,
                                    90,
                                    14,
                                    List.of(
                                            new PriceSpec("A", "Hàng đầu", 350_000),
                                            new PriceSpec("B", "Khu sau", 250_000))),
                            SessionSpec.on(
                                    DayOfWeek.SATURDAY,
                                    11,
                                    20,
                                    0,
                                    90,
                                    14,
                                    List.of(
                                            new PriceSpec("A", "Hàng đầu", 350_000),
                                            new PriceSpec("B", "Khu sau", 250_000))))),
            new EventSpec(
                    "open-mic-comedy-thu-nam",
                    "Open Mic Comedy Thứ Năm",
                    "Đêm open mic hằng tuần — nơi các diễn viên hài thử chất liệu mới.",
                    """
                    8–10 diễn viên, mỗi người 7 phút. Chất liệu mới, chưa từng diễn ở đâu.

                    Muốn đăng ký lên diễn? Nhắn fanpage Cười Club trước thứ Ba.

                    Chương trình dành cho khán giả từ 16 tuổi, có sử dụng ngôn từ người lớn. Vui lòng có mặt trước 20 phút; vào muộn sẽ được xếp chỗ sau khi tiết mục đang diễn kết thúc.

                    Đơn vị tổ chức: Cười Club.""",
                    "san-khau",
                    "cuoi-club",
                    poster("open-mic-comedy-thu-nam"),
                    PUBLISHED,
                    List.of(
                            SessionSpec.on(
                                    DayOfWeek.THURSDAY,
                                    3,
                                    20,
                                    0,
                                    120,
                                    10,
                                    List.of(
                                            new PriceSpec("A", "Hàng đầu", 180_000),
                                            new PriceSpec("B", "Khu sau", 120_000))),
                            SessionSpec.on(
                                    DayOfWeek.THURSDAY,
                                    10,
                                    20,
                                    0,
                                    120,
                                    10,
                                    List.of(
                                            new PriceSpec("A", "Hàng đầu", 180_000),
                                            new PriceSpec("B", "Khu sau", 120_000))),
                            SessionSpec.on(
                                    DayOfWeek.THURSDAY,
                                    17,
                                    20,
                                    0,
                                    120,
                                    10,
                                    List.of(
                                            new PriceSpec("A", "Hàng đầu", 180_000),
                                            new PriceSpec("B", "Khu sau", 120_000))))),
            new EventSpec(
                    "hai-doc-thoai-song-mot-minh-o-ha-noi",
                    "Hài Độc Thoại: Sống Một Mình Ở Hà Nội",
                    "Solo show của diễn viên Bá Dũng về chuyện thuê nhà, hẹn hò và gửi xe.",
                    """
                    Solo show dài 75 phút, kết hợp kể chuyện và tương tác khán giả.

                    Chương trình dành cho khán giả từ 16 tuổi, có sử dụng ngôn từ người lớn. Vui lòng có mặt trước 20 phút; vào muộn sẽ được xếp chỗ sau khi tiết mục đang diễn kết thúc.

                    Đơn vị tổ chức: Tầng Gác Comedy.""",
                    "san-khau",
                    "tang-gac-comedy",
                    poster("hai-doc-thoai-song-mot-minh-o-ha-noi"),
                    PUBLISHED,
                    List.of(
                            SessionSpec.on(
                                    DayOfWeek.SATURDAY,
                                    6,
                                    20,
                                    0,
                                    75,
                                    20,
                                    List.of(
                                            new PriceSpec("A", "Hàng đầu", 320_000),
                                            new PriceSpec("B", "Khu sau", 220_000))),
                            SessionSpec.on(
                                    DayOfWeek.SATURDAY,
                                    13,
                                    20,
                                    0,
                                    75,
                                    20,
                                    List.of(
                                            new PriceSpec("A", "Hàng đầu", 320_000),
                                            new PriceSpec("B", "Khu sau", 220_000))))),
            new EventSpec(
                    "improv-show-khong-kich-ban",
                    "Improv Show: Không Kịch Bản",
                    "Kịch ứng tác — mọi tình huống do khán giả đề xuất.",
                    """
                    Năm diễn viên, không kịch bản, không tập trước. Khán giả đưa ra chủ đề, diễn viên ứng tác tại chỗ.

                    Phù hợp cho khán giả từ 13 tuổi.

                    Đơn vị tổ chức: Nhóm kịch ứng tác Ngẫu Hứng.""",
                    "san-khau",
                    "tang-gac-comedy",
                    poster("improv-show-khong-kich-ban"),
                    PUBLISHED,
                    List.of(SessionSpec.on(
                            DayOfWeek.FRIDAY,
                            8,
                            20,
                            0,
                            90,
                            20,
                            List.of(new PriceSpec("A", "Hàng đầu", 250_000), new PriceSpec("B", "Khu sau", 180_000))))),
            new EventSpec(
                    "kich-kinh-di-ngoi-nha-bi-an",
                    "Kịch Kinh Dị: Ngôi Nhà Bí Ẩn",
                    "Vở kịch kinh dị tâm lý — không dành cho người yếu tim.",
                    """
                    Một gia đình chuyển tới căn nhà cổ ở ngoại ô và những chuyện lạ bắt đầu xảy ra mỗi đêm.

                    Đạo diễn: Phan Minh Tuấn. Diễn viên: Thu Hương · Hữu Đạt · Bảo Trâm.

                    Không phù hợp với trẻ em dưới 13 tuổi.

                    Vui lòng có mặt trước giờ diễn 30 phút. Không quay phim, chụp ảnh có đèn flash trong lúc diễn. Trẻ em từ 6 tuổi trở lên mua vé như người lớn.

                    Đơn vị tổ chức: Sân khấu kịch IDECAF.""",
                    "san-khau",
                    "idecaf",
                    poster("kich-kinh-di-ngoi-nha-bi-an"),
                    PUBLISHED,
                    List.of(
                            SessionSpec.on(
                                    DayOfWeek.SATURDAY,
                                    5,
                                    19,
                                    30,
                                    130,
                                    21,
                                    List.of(
                                            new PriceSpec("A", "Khu A (hàng đầu)", 400_000),
                                            new PriceSpec("B", "Khu B", 330_000),
                                            new PriceSpec("C", "Lầu", 250_000))),
                            SessionSpec.on(
                                    DayOfWeek.SUNDAY,
                                    5,
                                    19,
                                    30,
                                    130,
                                    21,
                                    List.of(
                                            new PriceSpec("A", "Khu A (hàng đầu)", 400_000),
                                            new PriceSpec("B", "Khu B", 330_000),
                                            new PriceSpec("C", "Lầu", 250_000))),
                            SessionSpec.on(
                                    DayOfWeek.SATURDAY,
                                    12,
                                    19,
                                    30,
                                    130,
                                    21,
                                    List.of(
                                            new PriceSpec("A", "Khu A (hàng đầu)", 400_000),
                                            new PriceSpec("B", "Khu B", 330_000),
                                            new PriceSpec("C", "Lầu", 250_000))))),
            new EventSpec(
                    "hai-kich-me-chong-nang-dau",
                    "Hài Kịch: Mẹ Chồng Nàng Dâu",
                    "Hài kịch gia đình về cuộc chiến căn bếp của hai thế hệ.",
                    """
                    Câu chuyện dở khóc dở cười khi nàng dâu thành phố về sống chung với mẹ chồng miền Tây.

                    Đạo diễn: Lê Thu Thuỷ. Diễn viên: Bá Dũng · Hồng Cúc Trẻ · Minh Khôi.

                    Vui lòng có mặt trước giờ diễn 30 phút. Không quay phim, chụp ảnh có đèn flash trong lúc diễn. Trẻ em từ 6 tuổi trở lên mua vé như người lớn.

                    Đơn vị tổ chức: Sân khấu kịch IDECAF.""",
                    "san-khau",
                    "idecaf",
                    poster("hai-kich-me-chong-nang-dau"),
                    PUBLISHED,
                    List.of(
                            SessionSpec.on(
                                    DayOfWeek.FRIDAY,
                                    15,
                                    19,
                                    30,
                                    140,
                                    30,
                                    List.of(
                                            new PriceSpec("A", "Khu A (hàng đầu)", 380_000),
                                            new PriceSpec("B", "Khu B", 300_000),
                                            new PriceSpec("C", "Lầu", 220_000))),
                            SessionSpec.on(
                                    DayOfWeek.SUNDAY,
                                    15,
                                    14,
                                    0,
                                    140,
                                    30,
                                    List.of(
                                            new PriceSpec("A", "Khu A (hàng đầu)", 380_000),
                                            new PriceSpec("B", "Khu B", 300_000),
                                            new PriceSpec("C", "Lầu", 220_000))))),
            new EventSpec(
                    "kich-kinh-dien-hamlet",
                    "Kịch Kinh Điển: Hamlet",
                    "Bi kịch của Shakespeare trong bản dàn dựng đương đại.",
                    """
                    Hamlet được đặt vào bối cảnh một tập đoàn gia đình hiện đại, giữ nguyên lời thoại kinh điển qua bản dịch tiếng Việt.

                    Đạo diễn: Trần Minh Đức. Vai Hamlet: Hoàng Lâm.

                    Vui lòng có mặt trước giờ diễn 30 phút. Không quay phim, chụp ảnh có đèn flash trong lúc diễn. Trẻ em từ 6 tuổi trở lên mua vé như người lớn.

                    Đơn vị tổ chức: Nhà hát Tuổi Trẻ.""",
                    "san-khau",
                    "nha-hat-tuoi-tre",
                    poster("kich-kinh-dien-hamlet"),
                    PUBLISHED,
                    List.of(
                            SessionSpec.on(
                                    DayOfWeek.SATURDAY,
                                    22,
                                    20,
                                    0,
                                    150,
                                    35,
                                    List.of(
                                            new PriceSpec("A", "Khu chính", 300_000),
                                            new PriceSpec("B", "Khu sau", 200_000))),
                            SessionSpec.on(
                                    DayOfWeek.SUNDAY,
                                    22,
                                    20,
                                    0,
                                    150,
                                    35,
                                    List.of(
                                            new PriceSpec("A", "Khu chính", 300_000),
                                            new PriceSpec("B", "Khu sau", 200_000))))),
            new EventSpec(
                    "kich-thieu-nhi-nang-tien-ca",
                    "Kịch Thiếu Nhi: Nàng Tiên Cá",
                    "Nhạc kịch thiếu nhi với rối, vũ đạo và hiệu ứng dưới nước.",
                    """
                    Truyện cổ Andersen được kể lại bằng âm nhạc, múa rối và hiệu ứng ánh sáng dưới đại dương.

                    Phù hợp cho trẻ từ 3 tuổi. Mỗi vé dành cho một khán giả, kể cả trẻ em.

                    Đơn vị tổ chức: Sân khấu Thiếu nhi Ánh Trăng.""",
                    "san-khau",
                    "nha-hat-ben-thanh",
                    poster("kich-thieu-nhi-nang-tien-ca"),
                    PUBLISHED,
                    List.of(
                            SessionSpec.on(
                                    DayOfWeek.SUNDAY,
                                    6,
                                    9,
                                    30,
                                    80,
                                    20,
                                    List.of(
                                            new PriceSpec("A", "Khu chính", 250_000),
                                            new PriceSpec("B", "Khu sau", 180_000))),
                            SessionSpec.on(
                                    DayOfWeek.SUNDAY,
                                    6,
                                    15,
                                    0,
                                    80,
                                    20,
                                    List.of(
                                            new PriceSpec("A", "Khu chính", 250_000),
                                            new PriceSpec("B", "Khu sau", 180_000))),
                            SessionSpec.on(
                                    DayOfWeek.SUNDAY,
                                    13,
                                    9,
                                    30,
                                    80,
                                    20,
                                    List.of(
                                            new PriceSpec("A", "Khu chính", 250_000),
                                            new PriceSpec("B", "Khu sau", 180_000))))),
            new EventSpec(
                    "cuoi-xuyen-viet-da-nang",
                    "Stand-up Comedy Tour: Cười Xuyên Việt — Đà Nẵng",
                    "Chặng Đà Nẵng của tour hài độc thoại 5 thành phố.",
                    """
                    Bốn diễn viên hài độc thoại, mỗi người một góc nhìn về miền Trung, ẩm thực và chuyện đi lại.

                    Diễn viên: Quang Tèo Trẻ · Minh Khôi · Thuỳ Linh · Quốc Anh.

                    Chương trình dành cho khán giả từ 16 tuổi, có sử dụng ngôn từ người lớn. Vui lòng có mặt trước 20 phút; vào muộn sẽ được xếp chỗ sau khi tiết mục đang diễn kết thúc.

                    Đơn vị tổ chức: Cười Club.""",
                    "san-khau",
                    "nha-hat-trung-vuong",
                    poster("cuoi-xuyen-viet-da-nang"),
                    PUBLISHED,
                    List.of(SessionSpec.on(
                            DayOfWeek.SATURDAY,
                            29,
                            20,
                            0,
                            120,
                            40,
                            List.of(
                                    new PriceSpec("A", "Khu chính", 450_000),
                                    new PriceSpec("B", "Ban công", 300_000))))),
            new EventSpec(
                    "hai-kich-tet-chuyen-nha-ba-hai",
                    "Hài Kịch Tết: Chuyện Nhà Bà Hai",
                    "Vở hài kịch Tết quy tụ dàn nghệ sĩ hài miền Nam.",
                    """
                    Cả nhà bà Hai cuống cuồng dọn nhà đón Tết thì đứa cháu đích tôn dắt bạn gái ngoại quốc về ra mắt.

                    Diễn viên: Hồng Cúc Trẻ · Hữu Đạt · Thanh Sang Trẻ · Bảo Trâm.

                    Vui lòng có mặt trước giờ diễn 30 phút. Không quay phim, chụp ảnh có đèn flash trong lúc diễn. Trẻ em từ 6 tuổi trở lên mua vé như người lớn.

                    Đơn vị tổ chức: Công ty TNHH Nghệ thuật Sài Thành.""",
                    "san-khau",
                    "nha-hat-tp-hcm",
                    poster("hai-kich-tet-chuyen-nha-ba-hai"),
                    PUBLISHED,
                    List.of(
                            SessionSpec.on(
                                    DayOfWeek.SATURDAY,
                                    49,
                                    19,
                                    30,
                                    150,
                                    45,
                                    List.of(
                                            new PriceSpec("A", "Tầng trệt", 650_000),
                                            new PriceSpec("B", "Lầu 1", 450_000),
                                            new PriceSpec("C", "Lầu 2", 300_000))),
                            SessionSpec.on(
                                    DayOfWeek.SUNDAY,
                                    49,
                                    19,
                                    30,
                                    150,
                                    45,
                                    List.of(
                                            new PriceSpec("A", "Tầng trệt", 650_000),
                                            new PriceSpec("B", "Lầu 1", 450_000),
                                            new PriceSpec("C", "Lầu 2", 300_000))))),
            new EventSpec(
                    "kich-duong-dai-nhung-nguoi-o-lai",
                    "Kịch Đương Đại: Những Người Ở Lại Thành Phố",
                    "Kịch thể nghiệm về những người trẻ không về quê ăn Tết.",
                    """
                    Bốn nhân vật, một căn hộ chung cư, đêm Ba mươi Tết. Vở diễn 80 phút không nghỉ giữa giờ.

                    Đạo diễn: Lê Vũ Long Hải.

                    Vui lòng có mặt trước giờ diễn 30 phút. Không quay phim, chụp ảnh có đèn flash trong lúc diễn. Trẻ em từ 6 tuổi trở lên mua vé như người lớn.

                    Đơn vị tổ chức: Nhóm kịch Thể Nghiệm Hà Nội.""",
                    "san-khau",
                    "lespace",
                    poster("kich-duong-dai-nhung-nguoi-o-lai"),
                    PUBLISHED,
                    List.of(SessionSpec.on(
                            DayOfWeek.FRIDAY,
                            27,
                            20,
                            0,
                            80,
                            30,
                            List.of(new PriceSpec("A", "Vé ngồi tự do", 280_000))))));
}
