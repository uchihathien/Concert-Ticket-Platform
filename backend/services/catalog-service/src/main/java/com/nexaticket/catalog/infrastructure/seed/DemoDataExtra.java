// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.catalog.infrastructure.seed;

import static com.nexaticket.catalog.infrastructure.seed.DemoCatalogSeeder.SeedStatus.PUBLISHED;
import static com.nexaticket.catalog.infrastructure.seed.DemoCatalogSeeder.ZoneSpec.seated;
import static com.nexaticket.catalog.infrastructure.seed.DemoCatalogSeeder.ZoneSpec.standing;

import com.nexaticket.catalog.infrastructure.seed.DemoCatalogSeeder.EventSpec;
import com.nexaticket.catalog.infrastructure.seed.DemoCatalogSeeder.PriceSpec;
import com.nexaticket.catalog.infrastructure.seed.DemoCatalogSeeder.SessionSpec;
import com.nexaticket.catalog.infrastructure.seed.DemoCatalogSeeder.VenueSpec;
import java.util.List;

/**
 * Phần mở rộng của catalog mẫu: thêm địa điểm ở nhiều thành phố và khoảng một trăm sự kiện.
 *
 * <p>Tách khỏi {@link DemoData} để phần dữ liệu "nòng cốt" — nơi mỗi sự kiện được chọn để phủ một
 * nhánh giao diện cụ thể — vẫn đọc được. Phần này chỉ có một mục đích: trang web trông như một sàn
 * bán vé đang hoạt động, với đủ thể loại, thành phố, mức giá và ngày diễn để mọi bộ lọc có kết quả.
 *
 * <p><b>Mọi nghệ sĩ, ban nhạc, diễn giả và chương trình ở đây đều hư cấu.</b> Địa điểm là địa điểm
 * thật nhưng sự kiện thì không — không gắn một sự kiện bịa đặt cho người thật. Ảnh bìa không lấy
 * từ đâu cả: {@link DemoPosterSeeder} vẽ bìa theo thể loại cho mọi sự kiện chưa có ảnh chụp.
 *
 * <p>Sức chứa giữ ở mức vừa phải (vài trăm ghế mỗi khán phòng, khu lớn dùng vé đứng) vì mỗi ghế
 * của mỗi suất là một dòng tồn kho ở Inventory.
 *
 * <p>Sinh bằng script; sửa tay vẫn được, chỉ cần giữ slug không trùng với {@link DemoData}.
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
                    "svd-quan-khu-7",
                    "Sân vận động Quân khu 7",
                    "TP. Hồ Chí Minh",
                    "202 Hoàng Văn Thụ, Tân Bình, TP. Hồ Chí Minh",
                    List.of(
                            standing("GA", "Sân cỏ (vé đứng)", 4000),
                            seated("A", "Khán đài A", 20, 30),
                            seated("B", "Khán đài B", 20, 30))),
            new VenueSpec(
                    "nha-hat-au-co",
                    "Nhà hát Âu Cơ",
                    "Hà Nội",
                    "8 Huỳnh Thúc Kháng, Ba Đình, Hà Nội",
                    List.of(seated("A", "Khu chính", 14, 20), seated("B", "Khu sau", 6, 18))),
            new VenueSpec(
                    "lespace",
                    "Trung tâm Văn hóa Pháp L'Espace",
                    "Hà Nội",
                    "24 Tràng Tiền, Hoàn Kiếm, Hà Nội",
                    List.of(seated("A", "Khán phòng", 10, 16))),
            new VenueSpec(
                    "cung-viet-xo",
                    "Cung Văn hóa Lao động Hữu nghị Việt Xô",
                    "Hà Nội",
                    "91 Trần Hưng Đạo, Hoàn Kiếm, Hà Nội",
                    List.of(seated("A", "Khu chính", 16, 24), seated("B", "Ban công", 8, 22))),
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
                    "quang-truong-2-4",
                    "Quảng trường 2 Tháng 4",
                    "Nha Trang",
                    "Đường Trần Phú, Nha Trang, Khánh Hòa",
                    List.of(standing("VIP", "Khu VIP sát sân khấu", 500), standing("GA", "Khu phổ thông", 5000))),
            new VenueSpec(
                    "nha-hat-tay-do",
                    "Nhà hát Tây Đô",
                    "Cần Thơ",
                    "Quận Ninh Kiều, Cần Thơ",
                    List.of(seated("A", "Khu chính", 14, 22), seated("B", "Khu sau", 6, 20))),
            new VenueSpec(
                    "cong-vien-bai-sau",
                    "Công viên Bãi Sau",
                    "Vũng Tàu",
                    "Đường Thùy Vân, Vũng Tàu, Bà Rịa – Vũng Tàu",
                    List.of(standing("VIP", "Khu VIP sát sân khấu", 300), standing("GA", "Khu phổ thông", 3000))),
            new VenueSpec(
                    "quang-truong-nguyen-tat-thanh",
                    "Quảng trường Nguyễn Tất Thành",
                    "Quy Nhơn",
                    "Đường An Dương Vương, Quy Nhơn, Bình Định",
                    List.of(standing("VIP", "Khu VIP sát sân khấu", 300), standing("GA", "Khu phổ thông", 4000))));

    static final List<EventSpec> EVENTS = List.of(
            new EventSpec(
                    "dem-nhac-sai-gon-xua",
                    "Sài Gòn Xưa — Đêm nhạc tình",
                    "Những tình khúc vượt thời gian qua giọng ca Hạ Vy và Minh Khang.",
                    """
                    Một đêm nhạc trở về những ca khúc trữ tình làm nên ký ức của nhiều thế hệ khán giả phương Nam.

                    Đội hình: Hạ Vy, Minh Khang, cùng dàn nhạc dây Sông Thu.

                    Chương trình dài khoảng hai tiếng rưỡi, có giờ nghỉ giữa hai phần.""",
                    "nhac-song",
                    "nha-hat-tp-hcm",
                    poster("dem-nhac-sai-gon-xua"),
                    PUBLISHED,
                    List.of(
                            new SessionSpec(
                                    9,
                                    20,
                                    150,
                                    30,
                                    List.of(
                                            new PriceSpec("A", "Tầng trệt", 950_000),
                                            new PriceSpec("B", "Lầu 1", 660_000),
                                            new PriceSpec("C", "Lầu 2", 480_000))),
                            new SessionSpec(
                                    10,
                                    20,
                                    150,
                                    30,
                                    List.of(
                                            new PriceSpec("A", "Tầng trệt", 950_000),
                                            new PriceSpec("B", "Lầu 1", 660_000),
                                            new PriceSpec("C", "Lầu 2", 480_000))))),
            new EventSpec(
                    "jazz-ben-song-sai-gon",
                    "Jazz bên sông",
                    "Bộ tứ Lam Phong và những bản jazz chuẩn mực trong không gian ấm cúng.",
                    """
                    Bộ tứ jazz Lam Phong mang đến các bản standard quen thuộc và một số sáng tác mới phối theo màu swing.

                    Đội hình: Lam Phong (saxophone), Bảo Ngân (piano), Tuấn Kiệt (contrabass), Duy Mạnh (trống).""",
                    "nhac-song",
                    "phong-tra-khong-ten",
                    poster("jazz-ben-song-sai-gon"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            6,
                            21,
                            120,
                            20,
                            List.of(
                                    new PriceSpec("VIP", "Bàn VIP sát sân khấu", 850_000),
                                    new PriceSpec("TB", "Bàn thường", 470_000))))),
            new EventSpec(
                    "lien-hoan-nhac-indie-da-lat",
                    "Liên hoan nhạc Indie Đà Lạt",
                    "Hai ngày, mười hai nhóm nhạc indie dưới bầu trời cao nguyên.",
                    """
                    Liên hoan ngoài trời quy tụ các nhóm nhạc indie trẻ từ khắp cả nước.

                    Đội hình: Đồi Thông Xanh, Mù Sương, Gió Lạ, Ngõ Nhỏ, The Pinecones và nhiều nhóm khác.

                    Khu ẩm thực và chợ phiên đồ handmade mở cửa từ 15 giờ mỗi ngày.""",
                    "nhac-song",
                    "quang-truong-lam-vien",
                    poster("lien-hoan-nhac-indie-da-lat"),
                    PUBLISHED,
                    List.of(
                            new SessionSpec(
                                    21,
                                    16,
                                    360,
                                    45,
                                    List.of(
                                            new PriceSpec("VIP", "Khu VIP", 650_000),
                                            new PriceSpec("GA", "Khu phổ thông", 260_000))),
                            new SessionSpec(
                                    22,
                                    16,
                                    360,
                                    45,
                                    List.of(
                                            new PriceSpec("VIP", "Khu VIP", 650_000),
                                            new PriceSpec("GA", "Khu phổ thông", 260_000))))),
            new EventSpec(
                    "dem-nhac-bien-nha-trang",
                    "Sóng — Đêm nhạc biển Nha Trang",
                    "Đại nhạc hội bên bờ biển với năm nghệ sĩ trẻ.",
                    """
                    Sân khấu ngoài trời dựng ngay trên quảng trường hướng ra biển.

                    Đội hình: Khánh Đan, Hoàng Nam, Bích Trâm, nhóm Mặt Trời Đỏ và DJ Tide.

                    Pháo hoa kết thúc chương trình lúc 22 giờ 30.""",
                    "nhac-song",
                    "quang-truong-2-4",
                    poster("dem-nhac-bien-nha-trang"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            27,
                            19,
                            210,
                            40,
                            List.of(
                                    new PriceSpec("VIP", "Khu VIP", 900_000),
                                    new PriceSpec("GA", "Khu phổ thông", 360_000))))),
            new EventSpec(
                    "acoustic-pho-co",
                    "Acoustic phố cổ",
                    "Guitar mộc và những bản ballad nhẹ nhàng giữa lòng Hà Nội.",
                    """
                    Một buổi tối acoustic gần gũi, không loa lớn, không hiệu ứng.

                    Đội hình: Thu Trang, Đức Hiếu, Vân Anh.""",
                    "nhac-song",
                    "lespace",
                    poster("acoustic-pho-co"),
                    PUBLISHED,
                    List.of(
                            new SessionSpec(4, 20, 100, 15, List.of(new PriceSpec("A", "Vé vào cửa", 380_000))),
                            new SessionSpec(11, 20, 100, 15, List.of(new PriceSpec("A", "Vé vào cửa", 380_000))))),
            new EventSpec(
                    "rock-the-capital",
                    "Rock the Capital",
                    "Đêm rock lớn nhất năm với sáu ban nhạc.",
                    """
                    Sáu ban nhạc rock thay nhau lên sân khấu trong hơn bốn tiếng.

                    Đội hình: Thép Nguội, Bão Cát, Phố Đêm, Cánh Diều Đen, Sấm Rền, The Wanderers.

                    Khu vé đứng sát sân khấu dành cho khán giả từ 16 tuổi.""",
                    "nhac-song",
                    "cung-quan-ngua",
                    poster("rock-the-capital"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            33,
                            18,
                            270,
                            50,
                            List.of(
                                    new PriceSpec("GA", "Sàn thi đấu (vé đứng)", 1_200_000),
                                    new PriceSpec("KA", "Khán đài A", 840_000),
                                    new PriceSpec("KB", "Khán đài B", 660_000))))),
            new EventSpec(
                    "dem-tinh-ca-mua-dong",
                    "Tình ca mùa đông",
                    "Những bản tình ca quen thuộc trong tiết trời se lạnh.",
                    """
                    Đêm nhạc tình ca với hai giọng ca nam nữ và dàn nhạc giao hưởng nhỏ.

                    Đội hình: Quốc Bảo Anh, Ngọc Diệp, dàn nhạc Thăng Long Strings.""",
                    "nhac-song",
                    "nha-hat-au-co",
                    poster("dem-tinh-ca-mua-dong"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            15,
                            20,
                            140,
                            30,
                            List.of(
                                    new PriceSpec("A", "Khu chính", 1_100_000),
                                    new PriceSpec("B", "Khu sau", 720_000))))),
            new EventSpec(
                    "bolero-que-huong",
                    "Bolero quê hương",
                    "Đêm nhạc bolero dành cho khán giả miền Tây.",
                    """
                    Những ca khúc bolero, dân ca Nam Bộ được thể hiện mộc mạc, chân tình.

                    Đội hình: Thanh Tâm, Hữu Phước, Kim Loan.""",
                    "nhac-song",
                    "nha-hat-tay-do",
                    poster("bolero-que-huong"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            12,
                            19,
                            150,
                            25,
                            List.of(
                                    new PriceSpec("A", "Khu chính", 450_000),
                                    new PriceSpec("B", "Khu sau", 290_000))))),
            new EventSpec(
                    "edm-summer-wave",
                    "Summer Wave EDM Festival",
                    "Lễ hội nhạc điện tử bên bờ biển Vũng Tàu.",
                    """
                    Tám DJ trong nước và khu vực, hệ thống âm thanh và ánh sáng ngoài trời.

                    Đội hình: DJ Nova, DJ Kairo, Lumen, Pulse Theory và bốn khách mời.

                    Chỉ dành cho khán giả từ 18 tuổi. Mang theo giấy tờ tùy thân.""",
                    "nhac-song",
                    "cong-vien-bai-sau",
                    poster("edm-summer-wave"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            40,
                            16,
                            420,
                            60,
                            List.of(
                                    new PriceSpec("VIP", "Khu VIP", 1_000_000),
                                    new PriceSpec("GA", "Khu phổ thông", 400_000))))),
            new EventSpec(
                    "dem-nhac-trinh-hue",
                    "Ở trọ — Đêm nhạc Trịnh tại Huế",
                    "Nhạc Trịnh giữa không gian cố đô.",
                    """
                    Những ca khúc nhạc Trịnh qua tiếng hát của hai giọng ca trẻ, phối khí cho piano và cello.

                    Đội hình: Mai Khuê, Hoài Nam.""",
                    "nhac-song",
                    "nha-hat-song-huong",
                    poster("dem-nhac-trinh-hue"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            18,
                            20,
                            120,
                            30,
                            List.of(
                                    new PriceSpec("A", "Khu chính", 520_000),
                                    new PriceSpec("B", "Khu sau", 340_000))))),
            new EventSpec(
                    "hip-hop-block-party",
                    "Hip-hop Block Party",
                    "Đêm rap và breakdance với các nghệ sĩ đường phố.",
                    """
                    Rap, beatbox và battle breakdance trên cùng một sân khấu.

                    Đội hình: Lửa Đô Thị, MC Gió, Vũ Đoàn B-Side, beatboxer Echo.""",
                    "nhac-song",
                    "nha-van-hoa-thanh-nien",
                    poster("hip-hop-block-party"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            8,
                            19,
                            180,
                            20,
                            List.of(
                                    new PriceSpec("GA", "Vé đứng sát sân khấu", 420_000),
                                    new PriceSpec("A", "Khán đài A", 290_000))))),
            new EventSpec(
                    "dem-nhac-cach-mang",
                    "Bài ca đất nước",
                    "Những ca khúc cách mạng bất hủ qua dàn hợp xướng.",
                    """
                    Dàn hợp xướng 60 giọng cùng dàn nhạc giao hưởng biểu diễn các ca khúc về quê hương, đất nước.

                    Đội hình: Hợp xướng Hồng Hà, nghệ sĩ độc tấu Thanh Hằng, chỉ huy Lê Minh Châu.""",
                    "nhac-song",
                    "nha-hat-lon",
                    poster("dem-nhac-cach-mang"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            25,
                            20,
                            120,
                            35,
                            List.of(
                                    new PriceSpec("A", "Tầng 1", 600_000),
                                    new PriceSpec("B", "Tầng 2", 420_000),
                                    new PriceSpec("C", "Ban công", 270_000))))),
            new EventSpec(
                    "kpop-cover-festival",
                    "K-pop Cover Festival",
                    "Cuộc thi nhảy cover K-pop vòng chung kết.",
                    """
                    Mười sáu nhóm nhảy xuất sắc nhất từ vòng loại tranh tài ở đêm chung kết.

                    Khách mời biểu diễn: nhóm nhảy Starlight Crew.""",
                    "nhac-song",
                    "secc",
                    poster("kpop-cover-festival"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            14,
                            18,
                            210,
                            25,
                            List.of(
                                    new PriceSpec("VIP", "Vé VIP", 350_000),
                                    new PriceSpec("STD", "Vé tiêu chuẩn", 210_000),
                                    new PriceSpec("GA", "Vé đứng", 140_000))))),
            new EventSpec(
                    "dem-nhac-dan-toc",
                    "Thanh âm đại ngàn",
                    "Nhạc cụ dân tộc Tây Nguyên và đương đại hòa quyện.",
                    """
                    Đàn t'rưng, cồng chiêng, đàn đá kết hợp cùng guitar điện và synthesizer.

                    Đội hình: nhóm Đại Ngàn, nghệ sĩ Y Krông, ca sĩ H'Lan.""",
                    "nhac-song",
                    "nha-hat-ben-thanh",
                    poster("dem-nhac-dan-toc"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            20,
                            20,
                            110,
                            30,
                            List.of(
                                    new PriceSpec("A", "Khu chính", 480_000),
                                    new PriceSpec("B", "Khu sau", 310_000))))),
            new EventSpec(
                    "dem-nhac-quy-nhon",
                    "Gió biển Quy Nhơn",
                    "Đêm nhạc ngoài trời bên vịnh Quy Nhơn.",
                    """
                    Đêm nhạc miễn phí khu phổ thông cho người dân địa phương, khu VIP có ghế ngồi và đồ uống.

                    Đội hình: Phương Linh, Trung Hiếu, ban nhạc Ghềnh Ráng.""",
                    "nhac-song",
                    "quang-truong-nguyen-tat-thanh",
                    poster("dem-nhac-quy-nhon"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            30,
                            19,
                            180,
                            40,
                            List.of(
                                    new PriceSpec("VIP", "Khu VIP", 500_000),
                                    new PriceSpec("GA", "Khu phổ thông", 200_000))))),
            new EventSpec(
                    "liveshow-mot-thoi-de-nho",
                    "Liveshow Một thời để nhớ",
                    "Liveshow kỷ niệm 20 năm ca hát của Thanh Bình.",
                    """
                    Hai mươi năm ca hát được kể lại qua ba chương: tuổi trẻ, xa nhà và trở về.

                    Khách mời: Hạ Vy, Minh Khang, nhóm Mây Trắng.""",
                    "nhac-song",
                    "nha-hat-hoa-binh",
                    poster("liveshow-mot-thoi-de-nho"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            45,
                            20,
                            180,
                            60,
                            List.of(
                                    new PriceSpec("A", "Tầng trệt", 1_500_000),
                                    new PriceSpec("B", "Tầng lửng", 1_050_000),
                                    new PriceSpec("C", "Ban công", 750_000))))),
            new EventSpec(
                    "dem-piano-chopin",
                    "Một đêm với Chopin",
                    "Độc tấu piano các tác phẩm của Chopin.",
                    """
                    Nghệ sĩ dương cầm Nguyễn Khánh Linh trình diễn các bản nocturne, ballade và polonaise.

                    Chương trình có phần giới thiệu ngắn trước mỗi tác phẩm.""",
                    "nhac-song",
                    "lespace",
                    poster("dem-piano-chopin"),
                    PUBLISHED,
                    List.of(new SessionSpec(16, 20, 100, 25, List.of(new PriceSpec("A", "Vé vào cửa", 450_000))))),
            new EventSpec(
                    "dem-nhac-xuan-da-nang",
                    "Xuân về trên phố",
                    "Đêm nhạc chào xuân tại Đà Nẵng.",
                    """
                    Những ca khúc mùa xuân quen thuộc qua tiếng hát của các nghệ sĩ miền Trung.

                    Đội hình: Hồng Nhung Trẻ, Quang Vinh, nhóm Sóng Hàn.""",
                    "nhac-song",
                    "nha-hat-trung-vuong",
                    poster("dem-nhac-xuan-da-nang"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            50,
                            20,
                            130,
                            30,
                            List.of(
                                    new PriceSpec("A", "Khu chính", 400_000),
                                    new PriceSpec("B", "Ban công", 240_000))))),
            new EventSpec(
                    "acoustic-can-tho",
                    "Acoustic bến Ninh Kiều",
                    "Guitar và giọng hát bên dòng sông Hậu.",
                    """
                    Đêm acoustic với những ca khúc pop, ballad được phối lại mộc mạc.

                    Đội hình: Minh Thư, Gia Huy.""",
                    "nhac-song",
                    "nha-hat-tay-do",
                    poster("acoustic-can-tho"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            7,
                            20,
                            100,
                            15,
                            List.of(
                                    new PriceSpec("A", "Khu chính", 300_000),
                                    new PriceSpec("B", "Khu sau", 200_000))))),
            new EventSpec(
                    "dem-nhac-giang-sinh",
                    "Giáng sinh an lành",
                    "Thánh ca và ca khúc Giáng sinh với dàn hợp xướng thiếu nhi.",
                    """
                    Dàn hợp xướng thiếu nhi Sao Mai cùng dàn nhạc dây trình diễn những ca khúc Giáng sinh.

                    Phù hợp cho gia đình có trẻ nhỏ.""",
                    "nhac-song",
                    "nha-hat-tp-hcm",
                    poster("dem-nhac-giang-sinh"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            17,
                            19,
                            100,
                            30,
                            List.of(
                                    new PriceSpec("A", "Tầng trệt", 550_000),
                                    new PriceSpec("B", "Lầu 1", 380_000),
                                    new PriceSpec("C", "Lầu 2", 280_000))))),
            new EventSpec(
                    "countdown-ha-noi",
                    "Countdown Hà Nội",
                    "Đếm ngược chào năm mới cùng sáu nghệ sĩ.",
                    """
                    Đại nhạc hội đếm ngược với sân khấu 360 độ và pháo hoa lúc giao thừa.

                    Đội hình: Khánh Đan, Hoàng Nam, Lửa Đô Thị, DJ Nova, nhóm Mặt Trời Đỏ, Bích Trâm.""",
                    "nhac-song",
                    "san-van-dong-quoc-gia",
                    poster("countdown-ha-noi"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            26,
                            20,
                            260,
                            45,
                            List.of(
                                    new PriceSpec("GA", "Sân trung tâm (vé đứng)", 800_000),
                                    new PriceSpec("KA", "Khán đài A", 600_000),
                                    new PriceSpec("KB", "Khán đài B", 480_000))))),
            new EventSpec(
                    "dem-nhac-van-cao",
                    "Thiên Thai — Nhạc Văn Cao",
                    "Những ca khúc bất hủ của nhạc sĩ Văn Cao.",
                    """
                    Đêm nhạc tưởng nhớ nhạc sĩ Văn Cao với phần phối khí mới cho dàn nhạc thính phòng.

                    Đội hình: Ngọc Diệp, Quốc Bảo Anh, Mai Khuê.""",
                    "nhac-song",
                    "cung-viet-xo",
                    poster("dem-nhac-van-cao"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            36,
                            20,
                            140,
                            40,
                            List.of(
                                    new PriceSpec("A", "Khu chính", 700_000),
                                    new PriceSpec("B", "Ban công", 420_000))))),
            new EventSpec(
                    "blues-night-sai-gon",
                    "Blues Night",
                    "Đêm nhạc blues và soul.",
                    """
                    Một đêm dành cho blues: guitar điện, harmonica và giọng hát khàn.

                    Đội hình: Blue Lotus Band, ca sĩ Diễm Hằng.""",
                    "nhac-song",
                    "phong-tra-khong-ten",
                    poster("blues-night-sai-gon"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            23,
                            21,
                            120,
                            25,
                            List.of(
                                    new PriceSpec("VIP", "Bàn VIP sát sân khấu", 700_000),
                                    new PriceSpec("TB", "Bàn thường", 390_000))))),
            new EventSpec(
                    "dem-nhac-hai-phong-hoa-phuong",
                    "Hoa phượng đỏ",
                    "Đêm nhạc về thành phố hoa phượng.",
                    """
                    Những ca khúc viết về Hải Phòng và tuổi học trò.

                    Đội hình: Hương Giang Trẻ, Đức Toàn, nhóm Cửa Biển.""",
                    "nhac-song",
                    "cung-viet-tiep",
                    poster("dem-nhac-hai-phong-hoa-phuong"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            19,
                            20,
                            120,
                            25,
                            List.of(
                                    new PriceSpec("A", "Khu chính", 350_000),
                                    new PriceSpec("B", "Ban công", 230_000))))),
            new EventSpec(
                    "opera-gala-dem-y",
                    "Opera Gala — Đêm Ý",
                    "Các trích đoạn opera Ý nổi tiếng.",
                    """
                    Ba giọng hát opera cùng dàn nhạc giao hưởng trình diễn trích đoạn của Verdi và Puccini.

                    Đội hình: soprano Lê Thu Hà, tenor Phạm Đức Minh, baritone Trần Quang, chỉ huy Hoàng Anh.""",
                    "nhac-song",
                    "nha-hat-lon",
                    poster("opera-gala-dem-y"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            55,
                            20,
                            140,
                            60,
                            List.of(
                                    new PriceSpec("A", "Tầng 1", 1_400_000),
                                    new PriceSpec("B", "Tầng 2", 980_000),
                                    new PriceSpec("C", "Ban công", 630_000))))),
            new EventSpec(
                    "rap-viet-ngoai-troi",
                    "Đường phố lên tiếng",
                    "Đại nhạc hội rap ngoài trời.",
                    """
                    Mười rapper và nhóm nhạc hip-hop trên sân khấu lớn ngoài trời.

                    Đội hình: Lửa Đô Thị, MC Gió, Kẻ Lữ Hành, Song Tử, cùng nhiều khách mời.""",
                    "nhac-song",
                    "svd-quan-khu-7",
                    poster("rap-viet-ngoai-troi"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            38,
                            17,
                            300,
                            50,
                            List.of(
                                    new PriceSpec("GA", "Sân cỏ (vé đứng)", 750_000),
                                    new PriceSpec("A", "Khán đài A", 560_000),
                                    new PriceSpec("B", "Khán đài B", 450_000))))),
            new EventSpec(
                    "dem-nhac-lofi",
                    "Lofi & Chill",
                    "Đêm nhạc lofi nhẹ nhàng, ánh đèn vàng.",
                    """
                    Nhạc lofi, neo-soul và bedroom pop trong không gian nhỏ.

                    Đội hình: Tiệm Mưa, Sáng Sớm, Lặng.""",
                    "nhac-song",
                    "nha-van-hoa-thanh-nien",
                    poster("dem-nhac-lofi"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            10,
                            20,
                            120,
                            20,
                            List.of(
                                    new PriceSpec("GA", "Vé đứng sát sân khấu", 320_000),
                                    new PriceSpec("A", "Khán đài A", 220_000))))),
            new EventSpec(
                    "nhac-hoi-sinh-vien",
                    "Nhạc hội sinh viên",
                    "Đêm nhạc của các ban nhạc sinh viên.",
                    """
                    Tám ban nhạc sinh viên đến từ các trường đại học tại Hà Nội.

                    Vé ưu đãi cho sinh viên khi xuất trình thẻ tại cửa.""",
                    "nhac-song",
                    "nha-hat-tuoi-tre",
                    poster("nhac-hoi-sinh-vien"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            13,
                            18,
                            180,
                            20,
                            List.of(
                                    new PriceSpec("A", "Khu chính", 150_000),
                                    new PriceSpec("B", "Khu sau", 100_000))))),
            new EventSpec(
                    "dem-nhac-tru-tinh-vung-tau",
                    "Biển nhớ",
                    "Nhạc trữ tình bên bờ biển Vũng Tàu.",
                    """
                    Đêm nhạc trữ tình ngoài trời, khu VIP có bàn ghế và đồ uống.

                    Đội hình: Thanh Tâm, Kim Loan, Hữu Phước.""",
                    "nhac-song",
                    "cong-vien-bai-sau",
                    poster("dem-nhac-tru-tinh-vung-tau"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            24,
                            19,
                            180,
                            35,
                            List.of(
                                    new PriceSpec("VIP", "Khu VIP", 450_000),
                                    new PriceSpec("GA", "Khu phổ thông", 180_000))))),
            new EventSpec(
                    "hoa-nhac-mua-he",
                    "Hòa nhạc mùa hè",
                    "Dàn nhạc giao hưởng trẻ biểu diễn ngoài trời.",
                    """
                    Dàn nhạc giao hưởng trẻ biểu diễn các tác phẩm của Vivaldi, Mozart và nhạc phim.

                    Chương trình phù hợp cho cả gia đình.""",
                    "nhac-song",
                    "quang-truong-lam-vien",
                    poster("hoa-nhac-mua-he"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            60,
                            17,
                            120,
                            40,
                            List.of(
                                    new PriceSpec("VIP", "Khu VIP", 300_000),
                                    new PriceSpec("GA", "Khu phổ thông", 120_000))))),
            new EventSpec(
                    "liveshow-chuyen-tinh-mua",
                    "Chuyện tình mùa mưa",
                    "Liveshow của ca sĩ Diễm Hằng.",
                    """
                    Liveshow đầu tiên của Diễm Hằng với những ca khúc trong album mới.

                    Khách mời: Blue Lotus Band, Minh Thư.""",
                    "nhac-song",
                    "nha-hat-ben-thanh",
                    poster("liveshow-chuyen-tinh-mua"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            42,
                            20,
                            150,
                            45,
                            List.of(
                                    new PriceSpec("A", "Khu chính", 800_000),
                                    new PriceSpec("B", "Khu sau", 520_000))))),
            new EventSpec(
                    "dem-nhac-cello",
                    "Cello & Những giấc mơ",
                    "Hòa nhạc thính phòng cho cello và piano.",
                    """
                    Nghệ sĩ cello Vũ Hoàng Long và nghệ sĩ piano Bảo Ngân trình diễn Bach, Saint-Saëns và Elgar.""",
                    "nhac-song",
                    "nha-hat-au-co",
                    poster("dem-nhac-cello"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            29,
                            20,
                            100,
                            30,
                            List.of(
                                    new PriceSpec("A", "Khu chính", 500_000),
                                    new PriceSpec("B", "Khu sau", 320_000))))),
            new EventSpec(
                    "dem-nhac-nha-trang-tinh-ca",
                    "Tình ca biển xanh",
                    "Những bản tình ca bên bờ biển Nha Trang.",
                    """
                    Đêm nhạc tình ca ngoài trời với dàn nhạc sống.

                    Đội hình: Quang Vinh, Phương Linh, Trung Hiếu.""",
                    "nhac-song",
                    "quang-truong-2-4",
                    poster("dem-nhac-nha-trang-tinh-ca"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            48,
                            19,
                            180,
                            45,
                            List.of(
                                    new PriceSpec("VIP", "Khu VIP", 550_000),
                                    new PriceSpec("GA", "Khu phổ thông", 220_000))))),
            new EventSpec(
                    "dem-nhac-da-qua",
                    "Đêm nhạc Hồi ức",
                    "Đêm nhạc đã diễn ra — giữ lại để tra cứu.",
                    """
                    Đêm nhạc hồi ức với những ca khúc thập niên 90.

                    Sự kiện đã diễn ra.""",
                    "nhac-song",
                    "nha-hat-hoa-binh",
                    poster("dem-nhac-da-qua"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            -12,
                            20,
                            140,
                            30,
                            List.of(
                                    new PriceSpec("A", "Tầng trệt", 600_000),
                                    new PriceSpec("B", "Tầng lửng", 420_000),
                                    new PriceSpec("C", "Ban công", 300_000))))),
            new EventSpec(
                    "rock-mien-tay",
                    "Rock miền Tây",
                    "Lễ hội rock đầu tiên tại Cần Thơ — mở bán sau.",
                    """
                    Năm ban nhạc rock từ TP. Hồ Chí Minh và Cần Thơ.

                    Vé mở bán trước ngày diễn 30 ngày.""",
                    "nhac-song",
                    "nha-hat-tay-do",
                    poster("rock-mien-tay"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            75,
                            19,
                            240,
                            30,
                            List.of(
                                    new PriceSpec("A", "Khu chính", 400_000),
                                    new PriceSpec("B", "Khu sau", 260_000))))),
            new EventSpec(
                    "kich-hon-truong-ba",
                    "Hồn Trương Ba, da hàng thịt",
                    "Vở kịch kinh điển được dàn dựng lại.",
                    """
                    Vở kịch kinh điển của sân khấu Việt Nam với dàn diễn viên trẻ và thiết kế sân khấu mới.

                    Đạo diễn: Trần Minh Đức. Diễn viên: Hoàng Lâm, Thu Hương, Bá Dũng.""",
                    "san-khau",
                    "nha-hat-tuoi-tre",
                    poster("kich-hon-truong-ba"),
                    PUBLISHED,
                    List.of(
                            new SessionSpec(
                                    5,
                                    20,
                                    120,
                                    20,
                                    List.of(
                                            new PriceSpec("A", "Khu chính", 350_000),
                                            new PriceSpec("B", "Khu sau", 230_000))),
                            new SessionSpec(
                                    6,
                                    20,
                                    120,
                                    20,
                                    List.of(
                                            new PriceSpec("A", "Khu chính", 350_000),
                                            new PriceSpec("B", "Khu sau", 230_000))),
                            new SessionSpec(
                                    12,
                                    20,
                                    120,
                                    20,
                                    List.of(
                                            new PriceSpec("A", "Khu chính", 350_000),
                                            new PriceSpec("B", "Khu sau", 230_000))))),
            new EventSpec(
                    "nhac-kich-co-be-ban-diem",
                    "Nhạc kịch Cô bé bán diêm",
                    "Nhạc kịch thiếu nhi dịp cuối năm.",
                    """
                    Câu chuyện cổ tích quen thuộc được kể lại bằng âm nhạc, vũ đạo và hiệu ứng ánh sáng.

                    Phù hợp cho trẻ từ 4 tuổi.""",
                    "san-khau",
                    "nha-hat-ben-thanh",
                    poster("nhac-kich-co-be-ban-diem"),
                    PUBLISHED,
                    List.of(
                            new SessionSpec(
                                    9,
                                    10,
                                    90,
                                    25,
                                    List.of(
                                            new PriceSpec("A", "Khu chính", 300_000),
                                            new PriceSpec("B", "Khu sau", 200_000))),
                            new SessionSpec(
                                    9,
                                    15,
                                    90,
                                    25,
                                    List.of(
                                            new PriceSpec("A", "Khu chính", 300_000),
                                            new PriceSpec("B", "Khu sau", 200_000))),
                            new SessionSpec(
                                    16,
                                    10,
                                    90,
                                    25,
                                    List.of(
                                            new PriceSpec("A", "Khu chính", 300_000),
                                            new PriceSpec("B", "Khu sau", 200_000))))),
            new EventSpec(
                    "ballet-ke-hat-de",
                    "Ballet Kẹp hạt dẻ",
                    "Vở ballet kinh điển của Tchaikovsky.",
                    """
                    Đoàn ballet trẻ cùng dàn nhạc giao hưởng biểu diễn trọn vẹn hai màn.

                    Biên đạo: Ngô Thùy Dung. Chỉ huy: Hoàng Anh.""",
                    "san-khau",
                    "nha-hat-lon",
                    poster("ballet-ke-hat-de"),
                    PUBLISHED,
                    List.of(
                            new SessionSpec(
                                    20,
                                    20,
                                    120,
                                    40,
                                    List.of(
                                            new PriceSpec("A", "Tầng 1", 1_300_000),
                                            new PriceSpec("B", "Tầng 2", 910_000),
                                            new PriceSpec("C", "Ban công", 580_000))),
                            new SessionSpec(
                                    21,
                                    20,
                                    120,
                                    40,
                                    List.of(
                                            new PriceSpec("A", "Tầng 1", 1_300_000),
                                            new PriceSpec("B", "Tầng 2", 910_000),
                                            new PriceSpec("C", "Ban công", 580_000))))),
            new EventSpec(
                    "cai-luong-doi-co-luu",
                    "Cải lương Đời cô Lựu",
                    "Vở cải lương kinh điển Nam Bộ.",
                    """
                    Vở cải lương nổi tiếng với những bài vọng cổ lay động lòng người.

                    Nghệ sĩ: Hồng Cúc Trẻ, Minh Vương Trẻ, Thanh Sang Trẻ.""",
                    "san-khau",
                    "nha-hat-tp-hcm",
                    poster("cai-luong-doi-co-luu"),
                    PUBLISHED,
                    List.of(
                            new SessionSpec(
                                    11,
                                    19,
                                    180,
                                    25,
                                    List.of(
                                            new PriceSpec("A", "Tầng trệt", 450_000),
                                            new PriceSpec("B", "Lầu 1", 320_000),
                                            new PriceSpec("C", "Lầu 2", 220_000))),
                            new SessionSpec(
                                    18,
                                    19,
                                    180,
                                    25,
                                    List.of(
                                            new PriceSpec("A", "Tầng trệt", 450_000),
                                            new PriceSpec("B", "Lầu 1", 320_000),
                                            new PriceSpec("C", "Lầu 2", 220_000))))),
            new EventSpec(
                    "hai-doc-thoai-cuoi-cung-noi",
                    "Cười cùng nỗi buồn",
                    "Đêm hài độc thoại của Quang Tèo Trẻ.",
                    """
                    Chín mươi phút hài độc thoại về công việc, gia đình và mạng xã hội.

                    Chương trình dành cho khán giả từ 16 tuổi.""",
                    "san-khau",
                    "nha-van-hoa-thanh-nien",
                    poster("hai-doc-thoai-cuoi-cung-noi"),
                    PUBLISHED,
                    List.of(
                            new SessionSpec(
                                    7,
                                    20,
                                    90,
                                    20,
                                    List.of(
                                            new PriceSpec("GA", "Vé đứng sát sân khấu", 350_000),
                                            new PriceSpec("A", "Khán đài A", 240_000))),
                            new SessionSpec(
                                    14,
                                    20,
                                    90,
                                    20,
                                    List.of(
                                            new PriceSpec("GA", "Vé đứng sát sân khấu", 350_000),
                                            new PriceSpec("A", "Khán đài A", 240_000))))),
            new EventSpec(
                    "kich-mua-ha-mat-ngot",
                    "Mùa hạ mật ngọt",
                    "Kịch tâm lý gia đình.",
                    """
                    Câu chuyện về ba thế hệ trong một gia đình Hà Nội và mùa hè cuối cùng bên nhau.

                    Đạo diễn: Lê Thu Thủy.""",
                    "san-khau",
                    "nha-hat-au-co",
                    poster("kich-mua-ha-mat-ngot"),
                    PUBLISHED,
                    List.of(
                            new SessionSpec(
                                    13,
                                    20,
                                    110,
                                    25,
                                    List.of(
                                            new PriceSpec("A", "Khu chính", 300_000),
                                            new PriceSpec("B", "Khu sau", 200_000))),
                            new SessionSpec(
                                    20,
                                    20,
                                    110,
                                    25,
                                    List.of(
                                            new PriceSpec("A", "Khu chính", 300_000),
                                            new PriceSpec("B", "Khu sau", 200_000))))),
            new EventSpec(
                    "mua-roi-nuoc-thang-long",
                    "Múa rối nước làng quê",
                    "Múa rối nước truyền thống với các tích trò dân gian.",
                    """
                    Các tích trò: Chú Tễu, Rước kiệu, Đánh cá, Múa rồng, Lê Lợi trả gươm.

                    Có phụ đề tiếng Anh trên màn hình.""",
                    "san-khau",
                    "cung-viet-xo",
                    poster("mua-roi-nuoc-thang-long"),
                    PUBLISHED,
                    List.of(
                            new SessionSpec(
                                    3,
                                    17,
                                    60,
                                    15,
                                    List.of(
                                            new PriceSpec("A", "Khu chính", 200_000),
                                            new PriceSpec("B", "Ban công", 120_000))),
                            new SessionSpec(
                                    4,
                                    17,
                                    60,
                                    15,
                                    List.of(
                                            new PriceSpec("A", "Khu chính", 200_000),
                                            new PriceSpec("B", "Ban công", 120_000))),
                            new SessionSpec(
                                    5,
                                    17,
                                    60,
                                    15,
                                    List.of(
                                            new PriceSpec("A", "Khu chính", 200_000),
                                            new PriceSpec("B", "Ban công", 120_000))))),
            new EventSpec(
                    "nhac-kich-chuyen-tinh-hue",
                    "Nhạc kịch Chuyện tình xứ Huế",
                    "Nhạc kịch lấy cảm hứng từ ca Huế.",
                    """
                    Một câu chuyện tình thời phong kiến được kể bằng ca Huế, nhã nhạc và múa đương đại.

                    Biên kịch: Tôn Nữ Minh Thư.""",
                    "san-khau",
                    "nha-hat-song-huong",
                    poster("nhac-kich-chuyen-tinh-hue"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            22,
                            20,
                            120,
                            30,
                            List.of(
                                    new PriceSpec("A", "Khu chính", 400_000),
                                    new PriceSpec("B", "Khu sau", 260_000))))),
            new EventSpec(
                    "ao-thuat-dem-ky-dieu",
                    "Đêm kỳ diệu — Ảo thuật",
                    "Show ảo thuật sân khấu lớn.",
                    """
                    Ảo thuật sân khấu, ảo thuật cận cảnh và màn thoát hiểm dưới nước.

                    Nghệ sĩ: Nguyễn Phong, Lily Magic.""",
                    "san-khau",
                    "nha-hat-hoa-binh",
                    poster("ao-thuat-dem-ky-dieu"),
                    PUBLISHED,
                    List.of(
                            new SessionSpec(
                                    15,
                                    19,
                                    100,
                                    25,
                                    List.of(
                                            new PriceSpec("A", "Tầng trệt", 500_000),
                                            new PriceSpec("B", "Tầng lửng", 350_000),
                                            new PriceSpec("C", "Ban công", 250_000))),
                            new SessionSpec(
                                    16,
                                    15,
                                    100,
                                    25,
                                    List.of(
                                            new PriceSpec("A", "Tầng trệt", 500_000),
                                            new PriceSpec("B", "Tầng lửng", 350_000),
                                            new PriceSpec("C", "Ban công", 250_000))))),
            new EventSpec(
                    "tuong-son-hau",
                    "Tuồng Sơn Hậu",
                    "Vở tuồng cổ kinh điển.",
                    """
                    Vở tuồng cổ Sơn Hậu do Nhà hát Tuồng biểu diễn, có giới thiệu ngắn về nghệ thuật tuồng trước giờ diễn.""",
                    "san-khau",
                    "nha-hat-trung-vuong",
                    poster("tuong-son-hau"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            19,
                            19,
                            120,
                            25,
                            List.of(
                                    new PriceSpec("A", "Khu chính", 250_000),
                                    new PriceSpec("B", "Ban công", 150_000))))),
            new EventSpec(
                    "kich-thanh-xuan-cua-chung-ta",
                    "Thanh xuân của chúng ta",
                    "Kịch hài lãng mạn về tuổi trẻ.",
                    """
                    Năm người bạn thân, mười năm sau khi ra trường, gặp lại trong một đám cưới.

                    Diễn viên: Bảo Trâm, Hữu Đạt, Minh Khôi, Thùy Linh, Quốc Anh.""",
                    "san-khau",
                    "nha-hat-ben-thanh",
                    poster("kich-thanh-xuan-cua-chung-ta"),
                    PUBLISHED,
                    List.of(
                            new SessionSpec(
                                    10,
                                    20,
                                    110,
                                    20,
                                    List.of(
                                            new PriceSpec("A", "Khu chính", 350_000),
                                            new PriceSpec("B", "Khu sau", 230_000))),
                            new SessionSpec(
                                    17,
                                    20,
                                    110,
                                    20,
                                    List.of(
                                            new PriceSpec("A", "Khu chính", 350_000),
                                            new PriceSpec("B", "Khu sau", 230_000))))),
            new EventSpec(
                    "mua-duong-dai-giao-mua",
                    "Giao mùa — Múa đương đại",
                    "Tác phẩm múa đương đại về bốn mùa.",
                    """
                    Tác phẩm múa đương đại dài 70 phút của biên đạo Lê Vũ Long Hải.

                    Âm nhạc gốc: nhóm Đại Ngàn.""",
                    "san-khau",
                    "lespace",
                    poster("mua-duong-dai-giao-mua"),
                    PUBLISHED,
                    List.of(new SessionSpec(24, 20, 70, 30, List.of(new PriceSpec("A", "Vé vào cửa", 300_000))))),
            new EventSpec(
                    "cheo-quan-am-thi-kinh",
                    "Chèo Quan Âm Thị Kính",
                    "Vở chèo cổ nổi tiếng.",
                    """
                    Vở chèo cổ do Nhà hát Chèo biểu diễn với các làn điệu truyền thống.""",
                    "san-khau",
                    "nha-hat-lon",
                    poster("cheo-quan-am-thi-kinh"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            28,
                            19,
                            150,
                            35,
                            List.of(
                                    new PriceSpec("A", "Tầng 1", 300_000),
                                    new PriceSpec("B", "Tầng 2", 210_000),
                                    new PriceSpec("C", "Ban công", 140_000))))),
            new EventSpec(
                    "xiec-mat-troi",
                    "Xiếc Mặt Trời",
                    "Chương trình xiếc gia đình.",
                    """
                    Nhào lộn trên không, tung hứng, xiếc thú nhỏ và hề.

                    Phù hợp cho mọi lứa tuổi.""",
                    "san-khau",
                    "cung-the-thao-tien-son",
                    poster("xiec-mat-troi"),
                    PUBLISHED,
                    List.of(
                            new SessionSpec(
                                    8,
                                    15,
                                    100,
                                    20,
                                    List.of(
                                            new PriceSpec("GA", "Sàn trung tâm (vé đứng)", 250_000),
                                            new PriceSpec("KA", "Khán đài A", 180_000),
                                            new PriceSpec("KB", "Khán đài B", 140_000))),
                            new SessionSpec(
                                    8,
                                    19,
                                    100,
                                    20,
                                    List.of(
                                            new PriceSpec("GA", "Sàn trung tâm (vé đứng)", 250_000),
                                            new PriceSpec("KA", "Khán đài A", 180_000),
                                            new PriceSpec("KB", "Khán đài B", 140_000))))),
            new EventSpec(
                    "kich-ngoai-khung-cua",
                    "Ngoài khung cửa",
                    "Kịch thể nghiệm một diễn viên.",
                    """
                    Một diễn viên, một căn phòng, một đêm dài. Kịch thể nghiệm dài 80 phút.

                    Diễn viên: Thu Hương.""",
                    "san-khau",
                    "lespace",
                    poster("kich-ngoai-khung-cua"),
                    PUBLISHED,
                    List.of(new SessionSpec(31, 20, 80, 30, List.of(new PriceSpec("A", "Vé vào cửa", 250_000))))),
            new EventSpec(
                    "nhac-kich-giac-mo-sai-gon",
                    "Nhạc kịch Giấc mơ Sài Gòn",
                    "Nhạc kịch về những người trẻ lập nghiệp.",
                    """
                    Câu chuyện về bốn người trẻ đến Sài Gòn lập nghiệp, kể bằng âm nhạc pop và vũ đạo hiện đại.

                    Đạo diễn: Phan Minh Tuấn. Âm nhạc: Khánh Đan.""",
                    "san-khau",
                    "nha-hat-tp-hcm",
                    poster("nhac-kich-giac-mo-sai-gon"),
                    PUBLISHED,
                    List.of(
                            new SessionSpec(
                                    35,
                                    20,
                                    140,
                                    45,
                                    List.of(
                                            new PriceSpec("A", "Tầng trệt", 650_000),
                                            new PriceSpec("B", "Lầu 1", 460_000),
                                            new PriceSpec("C", "Lầu 2", 320_000))),
                            new SessionSpec(
                                    36,
                                    20,
                                    140,
                                    45,
                                    List.of(
                                            new PriceSpec("A", "Tầng trệt", 650_000),
                                            new PriceSpec("B", "Lầu 1", 460_000),
                                            new PriceSpec("C", "Lầu 2", 320_000))))),
            new EventSpec(
                    "hai-tet-cuoi-nam",
                    "Hài Tết — Gặp nhau cuối năm",
                    "Chương trình hài kịch tổng kết năm.",
                    """
                    Các tiểu phẩm hài về những chuyện nổi bật trong năm.

                    Nghệ sĩ: Bá Dũng, Quang Tèo Trẻ, Thu Hương, Hữu Đạt.""",
                    "san-khau",
                    "cung-viet-xo",
                    poster("hai-tet-cuoi-nam"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            52,
                            19,
                            120,
                            40,
                            List.of(
                                    new PriceSpec("A", "Khu chính", 400_000),
                                    new PriceSpec("B", "Ban công", 240_000))))),
            new EventSpec(
                    "kich-thieu-nhi-cay-khe",
                    "Ăn khế trả vàng",
                    "Kịch thiếu nhi từ truyện cổ tích.",
                    """
                    Truyện cổ tích Cây khế được dựng thành vở kịch vui nhộn cho thiếu nhi.

                    Phù hợp cho trẻ từ 3 tuổi.""",
                    "san-khau",
                    "nha-hat-tuoi-tre",
                    poster("kich-thieu-nhi-cay-khe"),
                    PUBLISHED,
                    List.of(
                            new SessionSpec(
                                    6,
                                    9,
                                    70,
                                    15,
                                    List.of(
                                            new PriceSpec("A", "Khu chính", 150_000),
                                            new PriceSpec("B", "Khu sau", 100_000))),
                            new SessionSpec(
                                    13,
                                    9,
                                    70,
                                    15,
                                    List.of(
                                            new PriceSpec("A", "Khu chính", 150_000),
                                            new PriceSpec("B", "Khu sau", 100_000))))),
            new EventSpec(
                    "dan-ca-quan-ho",
                    "Quan họ — Người ơi người ở",
                    "Đêm dân ca quan họ Bắc Ninh.",
                    """
                    Các liền anh, liền chị biểu diễn những làn điệu quan họ cổ và mới.""",
                    "san-khau",
                    "nha-hat-au-co",
                    poster("dan-ca-quan-ho"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            23,
                            20,
                            100,
                            30,
                            List.of(
                                    new PriceSpec("A", "Khu chính", 250_000),
                                    new PriceSpec("B", "Khu sau", 160_000))))),
            new EventSpec(
                    "ballet-ho-thien-nga-da-nang",
                    "Ballet Romeo và Juliet",
                    "Ballet cổ điển tại Đà Nẵng.",
                    """
                    Vở ballet Romeo và Juliet trên nền nhạc Prokofiev, biểu diễn bởi đoàn ballet trẻ.""",
                    "san-khau",
                    "nha-hat-trung-vuong",
                    poster("ballet-ho-thien-nga-da-nang"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            44,
                            20,
                            120,
                            45,
                            List.of(
                                    new PriceSpec("A", "Khu chính", 700_000),
                                    new PriceSpec("B", "Ban công", 420_000))))),
            new EventSpec(
                    "dien-anh-hoa-nhac-phim",
                    "Hòa nhạc nhạc phim",
                    "Nhạc phim nổi tiếng với dàn nhạc giao hưởng.",
                    """
                    Dàn nhạc giao hưởng trình diễn nhạc phim kinh điển, có trình chiếu hình ảnh minh họa.

                    Chỉ huy: Lê Minh Châu.""",
                    "san-khau",
                    "nha-hat-hoa-binh",
                    poster("dien-anh-hoa-nhac-phim"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            39,
                            20,
                            120,
                            45,
                            List.of(
                                    new PriceSpec("A", "Tầng trệt", 750_000),
                                    new PriceSpec("B", "Tầng lửng", 520_000),
                                    new PriceSpec("C", "Ban công", 380_000))))),
            new EventSpec(
                    "kich-da-dien-cu",
                    "Kịch Thời gian ngừng lại",
                    "Vở kịch đã diễn — giữ lại để tra cứu.",
                    """
                    Vở kịch về một gia đình trong thời bao cấp.

                    Sự kiện đã diễn ra.""",
                    "san-khau",
                    "nha-hat-tuoi-tre",
                    poster("kich-da-dien-cu"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            -8,
                            20,
                            110,
                            20,
                            List.of(
                                    new PriceSpec("A", "Khu chính", 300_000),
                                    new PriceSpec("B", "Khu sau", 200_000))))),
            new EventSpec(
                    "giai-bong-da-cup-mua-xuan",
                    "Cúp Mùa Xuân — Trận tranh cúp",
                    "Trận tranh cúp bóng đá giao hữu đầu năm.",
                    """
                    Hai câu lạc bộ dẫn đầu mùa giải gặp nhau trong trận tranh cúp truyền thống.

                    Mở cửa sân từ 16 giờ.""",
                    "the-thao",
                    "svd-quan-khu-7",
                    poster("giai-bong-da-cup-mua-xuan"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            16,
                            18,
                            120,
                            25,
                            List.of(
                                    new PriceSpec("GA", "Sân cỏ (vé đứng)", 250_000),
                                    new PriceSpec("A", "Khán đài A", 190_000),
                                    new PriceSpec("B", "Khán đài B", 150_000))))),
            new EventSpec(
                    "bong-chuyen-nu-quoc-te",
                    "Giải bóng chuyền nữ quốc tế",
                    "Vòng chung kết giải bóng chuyền nữ.",
                    """
                    Bốn đội tuyển nữ thi đấu vòng chung kết, hai trận mỗi ngày.

                    Vé có giá trị cả ngày thi đấu.""",
                    "the-thao",
                    "cung-quan-ngua",
                    poster("bong-chuyen-nu-quoc-te"),
                    PUBLISHED,
                    List.of(
                            new SessionSpec(
                                    12,
                                    14,
                                    300,
                                    20,
                                    List.of(
                                            new PriceSpec("GA", "Sàn thi đấu (vé đứng)", 200_000),
                                            new PriceSpec("KA", "Khán đài A", 140_000),
                                            new PriceSpec("KB", "Khán đài B", 110_000))),
                            new SessionSpec(
                                    13,
                                    14,
                                    300,
                                    20,
                                    List.of(
                                            new PriceSpec("GA", "Sàn thi đấu (vé đứng)", 200_000),
                                            new PriceSpec("KA", "Khán đài A", 140_000),
                                            new PriceSpec("KB", "Khán đài B", 110_000))))),
            new EventSpec(
                    "giai-chay-dem-sai-gon",
                    "Saigon Night Run",
                    "Giải chạy đêm 5 km và 10 km.",
                    """
                    Cung đường chạy quanh khu đô thị mới Quận 7, xuất phát và về đích tại SECC.

                    Vé bao gồm áo, số đeo, huy chương hoàn thành và nước uống.""",
                    "the-thao",
                    "secc",
                    poster("giai-chay-dem-sai-gon"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            29,
                            19,
                            180,
                            60,
                            List.of(
                                    new PriceSpec("VIP", "Vé VIP", 450_000),
                                    new PriceSpec("STD", "Vé tiêu chuẩn", 270_000),
                                    new PriceSpec("GA", "Vé đứng", 180_000))))),
            new EventSpec(
                    "muay-thai-dem-chien-binh",
                    "Đêm chiến binh — Muay Thái",
                    "Sự kiện võ thuật Muay Thái chuyên nghiệp.",
                    """
                    Mười trận đấu Muay Thái, trận chính tranh đai hạng 63,5 kg.

                    Khán giả dưới 16 tuổi cần có người lớn đi cùng.""",
                    "the-thao",
                    "nha-van-hoa-thanh-nien",
                    poster("muay-thai-dem-chien-binh"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            18,
                            18,
                            240,
                            30,
                            List.of(
                                    new PriceSpec("GA", "Vé đứng sát sân khấu", 500_000),
                                    new PriceSpec("A", "Khán đài A", 350_000))))),
            new EventSpec(
                    "bong-ro-all-star",
                    "All-Star bóng rổ",
                    "Trận đấu ngôi sao bóng rổ.",
                    """
                    Những cầu thủ xuất sắc nhất mùa giải thi đấu trận ngôi sao.

                    Có thi ném 3 điểm và úp rổ giữa hai hiệp.""",
                    "the-thao",
                    "cung-the-thao-tien-son",
                    poster("bong-ro-all-star"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            22,
                            18,
                            150,
                            30,
                            List.of(
                                    new PriceSpec("GA", "Sàn trung tâm (vé đứng)", 300_000),
                                    new PriceSpec("KA", "Khán đài A", 210_000),
                                    new PriceSpec("KB", "Khán đài B", 160_000))))),
            new EventSpec(
                    "esports-lien-quan-chung-ket",
                    "Chung kết Esports mùa hè",
                    "Chung kết giải thể thao điện tử.",
                    """
                    Hai đội mạnh nhất mùa giải tranh chức vô địch theo thể thức Bo7.

                    Màn hình LED lớn và khu trải nghiệm game.""",
                    "the-thao",
                    "secc",
                    poster("esports-lien-quan-chung-ket"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            34,
                            13,
                            360,
                            40,
                            List.of(
                                    new PriceSpec("VIP", "Vé VIP", 300_000),
                                    new PriceSpec("STD", "Vé tiêu chuẩn", 180_000),
                                    new PriceSpec("GA", "Vé đứng", 120_000))))),
            new EventSpec(
                    "marathon-ha-noi-mua-thu",
                    "Marathon Hà Nội mùa thu",
                    "Giải chạy 21 km và 42 km.",
                    """
                    Cung đường chạy qua hồ Gươm, hồ Tây và phố cổ.

                    Vé bao gồm bộ vật phẩm, nước uống trên đường chạy và huy chương.""",
                    "the-thao",
                    "cung-quan-ngua",
                    poster("marathon-ha-noi-mua-thu"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            58,
                            5,
                            360,
                            90,
                            List.of(
                                    new PriceSpec("GA", "Sàn thi đấu (vé đứng)", 650_000),
                                    new PriceSpec("KA", "Khán đài A", 460_000),
                                    new PriceSpec("KB", "Khán đài B", 360_000))))),
            new EventSpec(
                    "bong-da-u23-giao-huu",
                    "Giao hữu U23",
                    "Trận giao hữu U23 quốc tế.",
                    """
                    Đội tuyển U23 thi đấu giao hữu chuẩn bị cho giải đấu khu vực.""",
                    "the-thao",
                    "san-van-dong-quoc-gia",
                    poster("bong-da-u23-giao-huu"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            32,
                            19,
                            120,
                            30,
                            List.of(
                                    new PriceSpec("GA", "Sân trung tâm (vé đứng)", 200_000),
                                    new PriceSpec("KA", "Khán đài A", 150_000),
                                    new PriceSpec("KB", "Khán đài B", 120_000))))),
            new EventSpec(
                    "quan-vot-giai-mo-rong",
                    "Giải quần vợt mở rộng",
                    "Vòng bán kết và chung kết quần vợt.",
                    """
                    Các tay vợt hàng đầu trong nước tranh tài ở vòng bán kết và chung kết.""",
                    "the-thao",
                    "cung-quan-ngua",
                    poster("quan-vot-giai-mo-rong"),
                    PUBLISHED,
                    List.of(
                            new SessionSpec(
                                    26,
                                    15,
                                    240,
                                    30,
                                    List.of(
                                            new PriceSpec("GA", "Sàn thi đấu (vé đứng)", 180_000),
                                            new PriceSpec("KA", "Khán đài A", 130_000),
                                            new PriceSpec("KB", "Khán đài B", 100_000))),
                            new SessionSpec(
                                    27,
                                    15,
                                    240,
                                    30,
                                    List.of(
                                            new PriceSpec("GA", "Sàn thi đấu (vé đứng)", 180_000),
                                            new PriceSpec("KA", "Khán đài A", 130_000),
                                            new PriceSpec("KB", "Khán đài B", 100_000))))),
            new EventSpec(
                    "dua-thuyen-song-han",
                    "Đua thuyền rồng sông Hàn",
                    "Lễ hội đua thuyền rồng truyền thống.",
                    """
                    Mười hai đội thuyền rồng tranh tài trên sông Hàn.

                    Vé khu khán đài có mái che và ghế ngồi.""",
                    "the-thao",
                    "cung-the-thao-tien-son",
                    poster("dua-thuyen-song-han"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            41,
                            8,
                            300,
                            40,
                            List.of(
                                    new PriceSpec("GA", "Sàn trung tâm (vé đứng)", 150_000),
                                    new PriceSpec("KA", "Khán đài A", 100_000),
                                    new PriceSpec("KB", "Khán đài B", 80_000))))),
            new EventSpec(
                    "vo-thuat-co-truyen",
                    "Đêm võ thuật cổ truyền",
                    "Biểu diễn và thi đấu võ cổ truyền.",
                    """
                    Các võ đường biểu diễn quyền thuật và thi đấu đối kháng.

                    Có màn biểu diễn võ Bình Định.""",
                    "the-thao",
                    "nha-hat-trung-vuong",
                    poster("vo-thuat-co-truyen"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            15,
                            19,
                            150,
                            25,
                            List.of(
                                    new PriceSpec("A", "Khu chính", 200_000),
                                    new PriceSpec("B", "Ban công", 120_000))))),
            new EventSpec(
                    "bong-da-derby-thu-do",
                    "Derby Thủ đô",
                    "Trận derby của hai câu lạc bộ Hà Nội.",
                    """
                    Trận cầu được chờ đợi nhất vòng đấu.

                    Mở cửa sân từ 17 giờ.""",
                    "the-thao",
                    "san-van-dong-quoc-gia",
                    poster("bong-da-derby-thu-do"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            9,
                            19,
                            120,
                            20,
                            List.of(
                                    new PriceSpec("GA", "Sân trung tâm (vé đứng)", 220_000),
                                    new PriceSpec("KA", "Khán đài A", 160_000),
                                    new PriceSpec("KB", "Khán đài B", 130_000))))),
            new EventSpec(
                    "lu-hanh-dap-xe-da-lat",
                    "Đạp xe Đà Lạt Tour",
                    "Giải đạp xe phong trào trên cung đường đèo.",
                    """
                    Hai cự ly 40 km và 80 km qua các cung đèo quanh Đà Lạt.

                    Vé bao gồm áo, số đeo, xe hỗ trợ và bữa trưa.""",
                    "the-thao",
                    "quang-truong-lam-vien",
                    poster("lu-hanh-dap-xe-da-lat"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            46,
                            6,
                            420,
                            60,
                            List.of(
                                    new PriceSpec("VIP", "Khu VIP", 800_000),
                                    new PriceSpec("GA", "Khu phổ thông", 320_000))))),
            new EventSpec(
                    "bong-chuyen-bai-bien",
                    "Bóng chuyền bãi biển Nha Trang",
                    "Giải bóng chuyền bãi biển mở rộng.",
                    """
                    Các đội nam, nữ thi đấu trên sân cát bên bờ biển.

                    Khu VIP có lều che nắng và đồ uống.""",
                    "the-thao",
                    "quang-truong-2-4",
                    poster("bong-chuyen-bai-bien"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            37,
                            15,
                            240,
                            30,
                            List.of(
                                    new PriceSpec("VIP", "Khu VIP", 200_000),
                                    new PriceSpec("GA", "Khu phổ thông", 80_000))))),
            new EventSpec(
                    "giai-chay-vung-tau",
                    "Vũng Tàu Beach Run",
                    "Giải chạy ven biển 10 km.",
                    """
                    Cung đường chạy ven biển Bãi Sau, xuất phát lúc bình minh.

                    Vé bao gồm áo, huy chương và nước uống.""",
                    "the-thao",
                    "cong-vien-bai-sau",
                    poster("giai-chay-vung-tau"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            53,
                            5,
                            180,
                            60,
                            List.of(
                                    new PriceSpec("VIP", "Khu VIP", 400_000),
                                    new PriceSpec("GA", "Khu phổ thông", 160_000))))),
            new EventSpec(
                    "bida-giai-vo-dich",
                    "Giải vô địch bi-a",
                    "Vòng chung kết giải bi-a carom.",
                    """
                    Tám cơ thủ xuất sắc nhất tranh tài vòng tứ kết đến chung kết.""",
                    "the-thao",
                    "nha-hat-tay-do",
                    poster("bida-giai-vo-dich"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            20,
                            14,
                            300,
                            20,
                            List.of(new PriceSpec("A", "Khu chính", 120_000), new PriceSpec("B", "Khu sau", 80_000))))),
            new EventSpec(
                    "hoi-thao-startup-sai-gon",
                    "Saigon Startup Summit",
                    "Hội nghị khởi nghiệp với 30 diễn giả.",
                    """
                    Hai ngày thảo luận về gọi vốn, sản phẩm và mở rộng thị trường.

                    Diễn giả: Trần Hoàng Phúc (nhà đầu tư), Lê Thị Minh Anh (nhà sáng lập), cùng 28 khách mời.

                    Vé VIP bao gồm bữa trưa và buổi giao lưu buổi tối.""",
                    "hoi-thao",
                    "secc",
                    poster("hoi-thao-startup-sai-gon"),
                    PUBLISHED,
                    List.of(
                            new SessionSpec(
                                    31,
                                    8,
                                    540,
                                    60,
                                    List.of(
                                            new PriceSpec("VIP", "Vé VIP", 2_000_000),
                                            new PriceSpec("STD", "Vé tiêu chuẩn", 1_200_000),
                                            new PriceSpec("GA", "Vé đứng", 800_000))),
                            new SessionSpec(
                                    32,
                                    8,
                                    540,
                                    60,
                                    List.of(
                                            new PriceSpec("VIP", "Vé VIP", 2_000_000),
                                            new PriceSpec("STD", "Vé tiêu chuẩn", 1_200_000),
                                            new PriceSpec("GA", "Vé đứng", 800_000))))),
            new EventSpec(
                    "hoi-thao-marketing-so",
                    "Digital Marketing Day",
                    "Xu hướng marketing số năm tới.",
                    """
                    Một ngày về quảng cáo, nội dung và dữ liệu khách hàng.

                    Diễn giả: Nguyễn Thu Hà, Phạm Quốc Việt, Đỗ Minh Nhật.""",
                    "hoi-thao",
                    "trung-tam-hoi-nghi",
                    poster("hoi-thao-marketing-so"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            17,
                            8,
                            480,
                            40,
                            List.of(
                                    new PriceSpec("VIP", "Vé VIP (hàng đầu)", 1_200_000),
                                    new PriceSpec("STD", "Vé tham dự", 720_000))))),
            new EventSpec(
                    "workshop-viet-cv",
                    "Workshop Viết CV và phỏng vấn",
                    "Buổi thực hành cho sinh viên mới ra trường.",
                    """
                    Hướng dẫn viết CV, thư xin việc và thực hành phỏng vấn thử.

                    Người hướng dẫn: Lê Thanh Mai (chuyên gia tuyển dụng).""",
                    "hoi-thao",
                    "lespace",
                    poster("workshop-viet-cv"),
                    PUBLISHED,
                    List.of(new SessionSpec(5, 9, 180, 15, List.of(new PriceSpec("A", "Vé vào cửa", 150_000))))),
            new EventSpec(
                    "hoi-thao-tri-tue-nhan-tao",
                    "AI cho người mới bắt đầu",
                    "Hội thảo nhập môn trí tuệ nhân tạo.",
                    """
                    Những khái niệm cơ bản về AI, học máy và cách ứng dụng vào công việc hằng ngày.

                    Diễn giả: TS. Nguyễn Văn Khoa, ThS. Trần Bích Ngọc.""",
                    "hoi-thao",
                    "cung-viet-xo",
                    poster("hoi-thao-tri-tue-nhan-tao"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            14,
                            8,
                            240,
                            25,
                            List.of(
                                    new PriceSpec("A", "Khu chính", 300_000),
                                    new PriceSpec("B", "Ban công", 180_000))))),
            new EventSpec(
                    "hoi-thao-tai-chinh-ca-nhan",
                    "Tài chính cá nhân cho người trẻ",
                    "Quản lý chi tiêu, tiết kiệm và đầu tư.",
                    """
                    Hội thảo về lập ngân sách, quỹ khẩn cấp và nguyên tắc đầu tư dài hạn.

                    Diễn giả: Phạm Hồng Sơn (chuyên gia tài chính).""",
                    "hoi-thao",
                    "nha-hat-ben-thanh",
                    poster("hoi-thao-tai-chinh-ca-nhan"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            11,
                            9,
                            180,
                            20,
                            List.of(
                                    new PriceSpec("A", "Khu chính", 250_000),
                                    new PriceSpec("B", "Khu sau", 160_000))))),
            new EventSpec(
                    "trien-lam-anh-di-san",
                    "Triển lãm ảnh Di sản",
                    "Triển lãm ảnh về di sản Việt Nam.",
                    """
                    Hơn 100 bức ảnh về di sản văn hóa và thiên nhiên Việt Nam.

                    Có buổi trò chuyện với các nhiếp ảnh gia vào 10 giờ mỗi ngày.""",
                    "hoi-thao",
                    "nha-hat-song-huong",
                    poster("trien-lam-anh-di-san"),
                    PUBLISHED,
                    List.of(
                            new SessionSpec(
                                    4,
                                    9,
                                    480,
                                    10,
                                    List.of(
                                            new PriceSpec("A", "Khu chính", 80_000),
                                            new PriceSpec("B", "Khu sau", 50_000))),
                            new SessionSpec(
                                    5,
                                    9,
                                    480,
                                    10,
                                    List.of(
                                            new PriceSpec("A", "Khu chính", 80_000),
                                            new PriceSpec("B", "Khu sau", 50_000))))),
            new EventSpec(
                    "hoi-thao-y-te-so",
                    "Y tế số 2027",
                    "Chuyển đổi số trong ngành y tế.",
                    """
                    Hội thảo dành cho bác sĩ, nhà quản lý bệnh viện và doanh nghiệp công nghệ y tế.

                    Diễn giả: PGS. TS. Lê Quang Huy, BS. Nguyễn Thị Lan.""",
                    "hoi-thao",
                    "trung-tam-hoi-nghi",
                    poster("hoi-thao-y-te-so"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            43,
                            8,
                            480,
                            50,
                            List.of(
                                    new PriceSpec("VIP", "Vé VIP (hàng đầu)", 1_500_000),
                                    new PriceSpec("STD", "Vé tham dự", 900_000))))),
            new EventSpec(
                    "workshop-pha-che-ca-phe",
                    "Workshop pha chế cà phê",
                    "Thực hành pha chế cà phê Việt và espresso.",
                    """
                    Học cách rang, xay và pha cà phê phin, espresso, latte art cơ bản.

                    Người hướng dẫn: barista Hoàng Duy.""",
                    "hoi-thao",
                    "quang-truong-lam-vien",
                    poster("workshop-pha-che-ca-phe"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            12,
                            9,
                            180,
                            20,
                            List.of(
                                    new PriceSpec("VIP", "Khu VIP", 400_000),
                                    new PriceSpec("GA", "Khu phổ thông", 160_000))))),
            new EventSpec(
                    "hoi-thao-du-lich-ben-vung",
                    "Du lịch bền vững miền Trung",
                    "Phát triển du lịch gắn với cộng đồng.",
                    """
                    Thảo luận về du lịch cộng đồng, bảo tồn và kinh tế địa phương.

                    Diễn giả: Trần Thị Thu (Hiệp hội Du lịch), Nguyễn Hữu Tài (doanh nghiệp lữ hành).""",
                    "hoi-thao",
                    "nha-hat-trung-vuong",
                    poster("hoi-thao-du-lich-ben-vung"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            27,
                            8,
                            300,
                            30,
                            List.of(
                                    new PriceSpec("A", "Khu chính", 300_000),
                                    new PriceSpec("B", "Ban công", 180_000))))),
            new EventSpec(
                    "hoi-thao-lap-trinh-web",
                    "Web Dev Conference",
                    "Hội nghị lập trình web.",
                    """
                    Các chủ đề: frontend hiện đại, hiệu năng, bảo mật và kiến trúc microservices.

                    Diễn giả: Đặng Minh Quân, Vũ Thị Hồng, Nguyễn Tiến Đạt.""",
                    "hoi-thao",
                    "secc",
                    poster("hoi-thao-lap-trinh-web"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            47,
                            8,
                            480,
                            50,
                            List.of(
                                    new PriceSpec("VIP", "Vé VIP", 900_000),
                                    new PriceSpec("STD", "Vé tiêu chuẩn", 540_000),
                                    new PriceSpec("GA", "Vé đứng", 360_000))))),
            new EventSpec(
                    "workshop-ve-mau-nuoc",
                    "Workshop vẽ màu nước",
                    "Vẽ phong cảnh bằng màu nước cho người mới.",
                    """
                    Buổi học ba tiếng, có sẵn dụng cụ vẽ.

                    Người hướng dẫn: họa sĩ Trịnh Mai Phương.""",
                    "hoi-thao",
                    "lespace",
                    poster("workshop-ve-mau-nuoc"),
                    PUBLISHED,
                    List.of(
                            new SessionSpec(9, 14, 180, 15, List.of(new PriceSpec("A", "Vé vào cửa", 350_000))),
                            new SessionSpec(16, 14, 180, 15, List.of(new PriceSpec("A", "Vé vào cửa", 350_000))))),
            new EventSpec(
                    "hoi-thao-nong-nghiep-cong-nghe-cao",
                    "Nông nghiệp công nghệ cao",
                    "Ứng dụng công nghệ vào nông nghiệp ĐBSCL.",
                    """
                    Hội thảo về tưới tiêu thông minh, truy xuất nguồn gốc và xuất khẩu nông sản.

                    Diễn giả: TS. Võ Thanh Bình, kỹ sư Lâm Ngọc Hân.""",
                    "hoi-thao",
                    "nha-hat-tay-do",
                    poster("hoi-thao-nong-nghiep-cong-nghe-cao"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            21,
                            8,
                            300,
                            30,
                            List.of(
                                    new PriceSpec("A", "Khu chính", 200_000),
                                    new PriceSpec("B", "Khu sau", 130_000))))),
            new EventSpec(
                    "hoi-thao-ky-nang-thuyet-trinh",
                    "Kỹ năng thuyết trình",
                    "Thực hành nói trước đám đông.",
                    """
                    Buổi thực hành có quay video và nhận xét trực tiếp.

                    Người hướng dẫn: Nguyễn Hoàng Yến.""",
                    "hoi-thao",
                    "nha-hat-au-co",
                    poster("hoi-thao-ky-nang-thuyet-trinh"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            8,
                            9,
                            210,
                            15,
                            List.of(
                                    new PriceSpec("A", "Khu chính", 300_000),
                                    new PriceSpec("B", "Khu sau", 200_000))))),
            new EventSpec(
                    "hoi-thao-bat-dong-san",
                    "Thị trường bất động sản 2027",
                    "Nhận định thị trường năm tới.",
                    """
                    Phân tích thị trường nhà ở, văn phòng và bất động sản nghỉ dưỡng.

                    Diễn giả: Lê Hoàng Long, Phạm Thu Trang.""",
                    "hoi-thao",
                    "nha-hat-tp-hcm",
                    poster("hoi-thao-bat-dong-san"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            30,
                            8,
                            300,
                            40,
                            List.of(
                                    new PriceSpec("A", "Tầng trệt", 800_000),
                                    new PriceSpec("B", "Lầu 1", 560_000),
                                    new PriceSpec("C", "Lầu 2", 400_000))))),
            new EventSpec(
                    "hoi-thao-giao-duc-stem",
                    "Giáo dục STEM",
                    "Hội thảo cho giáo viên và phụ huynh.",
                    """
                    Phương pháp dạy STEM ở bậc tiểu học và trung học cơ sở, có trưng bày mô hình robot.""",
                    "hoi-thao",
                    "cung-viet-tiep",
                    poster("hoi-thao-giao-duc-stem"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            25,
                            8,
                            240,
                            25,
                            List.of(
                                    new PriceSpec("A", "Khu chính", 100_000),
                                    new PriceSpec("B", "Ban công", 60_000))))),
            new EventSpec(
                    "hoi-thao-an-ninh-mang",
                    "An ninh mạng cho doanh nghiệp",
                    "Phòng chống tấn công mạng.",
                    """
                    Các mối đe dọa phổ biến, cách phòng tránh và ứng phó sự cố.

                    Diễn giả: Trần Đức Thắng, Nguyễn Ngọc Ánh.""",
                    "hoi-thao",
                    "trung-tam-hoi-nghi",
                    poster("hoi-thao-an-ninh-mang"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            54,
                            8,
                            420,
                            50,
                            List.of(
                                    new PriceSpec("VIP", "Vé VIP (hàng đầu)", 1_100_000),
                                    new PriceSpec("STD", "Vé tham dự", 660_000))))),
            new EventSpec(
                    "hoi-thao-sach-va-doc",
                    "Ngày hội Sách và Đọc",
                    "Giao lưu tác giả và hội chợ sách.",
                    """
                    Giao lưu với các nhà văn, ký tặng sách và hội chợ sách giảm giá.

                    Khách mời: nhà văn Nguyễn Thanh Vân, Lê Minh Khuê Trẻ.""",
                    "hoi-thao",
                    "nha-van-hoa-thanh-nien",
                    poster("hoi-thao-sach-va-doc"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            15,
                            9,
                            480,
                            15,
                            List.of(
                                    new PriceSpec("GA", "Vé đứng sát sân khấu", 50_000),
                                    new PriceSpec("A", "Khán đài A", 40_000))))),
            new EventSpec(
                    "le-hoi-am-thuc-duong-pho",
                    "Lễ hội ẩm thực đường phố",
                    "Hơn 80 gian hàng ẩm thực ba miền.",
                    """
                    Ba ngày lễ hội với món ăn đường phố từ khắp ba miền.

                    Vé vào cửa kèm 3 phiếu đổi món.""",
                    "khac",
                    "cong-vien-bien-dong",
                    poster("le-hoi-am-thuc-duong-pho"),
                    PUBLISHED,
                    List.of(
                            new SessionSpec(
                                    10,
                                    16,
                                    360,
                                    20,
                                    List.of(
                                            new PriceSpec("VIP", "Khu VIP", 150_000),
                                            new PriceSpec("GA", "Khu phổ thông", 70_000))),
                            new SessionSpec(
                                    11,
                                    16,
                                    360,
                                    20,
                                    List.of(
                                            new PriceSpec("VIP", "Khu VIP", 150_000),
                                            new PriceSpec("GA", "Khu phổ thông", 70_000))),
                            new SessionSpec(
                                    12,
                                    16,
                                    360,
                                    20,
                                    List.of(
                                            new PriceSpec("VIP", "Khu VIP", 150_000),
                                            new PriceSpec("GA", "Khu phổ thông", 70_000))))),
            new EventSpec(
                    "hoi-cho-tet-handmade",
                    "Hội chợ Tết handmade",
                    "Chợ phiên đồ thủ công dịp Tết.",
                    """
                    Hơn 100 gian hàng đồ thủ công, quà Tết và workshop gói bánh chưng.""",
                    "khac",
                    "secc",
                    poster("hoi-cho-tet-handmade"),
                    PUBLISHED,
                    List.of(
                            new SessionSpec(
                                    49,
                                    9,
                                    600,
                                    30,
                                    List.of(
                                            new PriceSpec("VIP", "Vé VIP", 50_000),
                                            new PriceSpec("STD", "Vé tiêu chuẩn", 30_000),
                                            new PriceSpec("GA", "Vé đứng", 20_000))),
                            new SessionSpec(
                                    50,
                                    9,
                                    600,
                                    30,
                                    List.of(
                                            new PriceSpec("VIP", "Vé VIP", 50_000),
                                            new PriceSpec("STD", "Vé tiêu chuẩn", 30_000),
                                            new PriceSpec("GA", "Vé đứng", 20_000))))),
            new EventSpec(
                    "le-hoi-den-long",
                    "Lễ hội đèn lồng",
                    "Đêm thả đèn và trưng bày đèn lồng nghệ thuật.",
                    """
                    Trưng bày đèn lồng nghệ thuật, thả đèn hoa đăng và biểu diễn nhạc dân tộc.""",
                    "khac",
                    "quang-truong-nguyen-tat-thanh",
                    poster("le-hoi-den-long"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            19,
                            18,
                            240,
                            20,
                            List.of(
                                    new PriceSpec("VIP", "Khu VIP", 100_000),
                                    new PriceSpec("GA", "Khu phổ thông", 40_000))))),
            new EventSpec(
                    "festival-hoa-da-lat",
                    "Festival Hoa Đà Lạt — Đêm khai mạc",
                    "Đêm khai mạc lễ hội hoa.",
                    """
                    Đêm khai mạc với trình diễn áo dài, nhạc hội và trình chiếu ánh sáng.

                    Khu VIP có ghế ngồi gần sân khấu.""",
                    "khac",
                    "quang-truong-lam-vien",
                    poster("festival-hoa-da-lat"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            62,
                            19,
                            180,
                            60,
                            List.of(
                                    new PriceSpec("VIP", "Khu VIP", 400_000),
                                    new PriceSpec("GA", "Khu phổ thông", 160_000))))),
            new EventSpec(
                    "trai-nghiem-thuc-te-ao",
                    "Triển lãm thực tế ảo",
                    "Khám phá vũ trụ bằng kính thực tế ảo.",
                    """
                    Mười khu trải nghiệm thực tế ảo về vũ trụ, đại dương và lịch sử.

                    Mỗi vé có giá trị 90 phút trải nghiệm.""",
                    "khac",
                    "secc",
                    poster("trai-nghiem-thuc-te-ao"),
                    PUBLISHED,
                    List.of(
                            new SessionSpec(
                                    6,
                                    9,
                                    600,
                                    10,
                                    List.of(
                                            new PriceSpec("VIP", "Vé VIP", 220_000),
                                            new PriceSpec("STD", "Vé tiêu chuẩn", 130_000),
                                            new PriceSpec("GA", "Vé đứng", 90_000))),
                            new SessionSpec(
                                    7,
                                    9,
                                    600,
                                    10,
                                    List.of(
                                            new PriceSpec("VIP", "Vé VIP", 220_000),
                                            new PriceSpec("STD", "Vé tiêu chuẩn", 130_000),
                                            new PriceSpec("GA", "Vé đứng", 90_000))))),
            new EventSpec(
                    "dem-hoi-trang-ram",
                    "Đêm hội trăng rằm",
                    "Trung thu cho thiếu nhi.",
                    """
                    Rước đèn, múa lân, phá cỗ và kể chuyện chú Cuội.

                    Phù hợp cho trẻ từ 3 đến 12 tuổi cùng phụ huynh.""",
                    "khac",
                    "nha-hat-tuoi-tre",
                    poster("dem-hoi-trang-ram"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            18,
                            17,
                            150,
                            20,
                            List.of(new PriceSpec("A", "Khu chính", 100_000), new PriceSpec("B", "Khu sau", 60_000))))),
            new EventSpec(
                    "cho-phien-cuoi-tuan",
                    "Chợ phiên cuối tuần",
                    "Chợ nông sản và đồ thủ công Cần Thơ.",
                    """
                    Chợ phiên với nông sản sạch, đặc sản miền Tây và nhạc đờn ca tài tử.""",
                    "khac",
                    "nha-hat-tay-do",
                    poster("cho-phien-cuoi-tuan"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            3,
                            7,
                            300,
                            10,
                            List.of(new PriceSpec("A", "Khu chính", 30_000), new PriceSpec("B", "Khu sau", 20_000))))),
            new EventSpec(
                    "le-hoi-bia-thu-cong",
                    "Lễ hội bia thủ công",
                    "Hơn 30 nhà nấu bia thủ công.",
                    """
                    Thử bia từ hơn 30 nhà nấu bia thủ công trong nước.

                    Chỉ dành cho khách từ 18 tuổi. Vé kèm ly kỷ niệm.""",
                    "khac",
                    "cong-vien-bai-sau",
                    poster("le-hoi-bia-thu-cong"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            35,
                            16,
                            360,
                            30,
                            List.of(
                                    new PriceSpec("VIP", "Khu VIP", 300_000),
                                    new PriceSpec("GA", "Khu phổ thông", 120_000))))),
            new EventSpec(
                    "trien-lam-xe-co",
                    "Triển lãm xe cổ",
                    "Trưng bày xe máy và ô tô cổ.",
                    """
                    Hơn 50 chiếc xe cổ, khu chụp ảnh và buổi trò chuyện với các nhà sưu tầm.""",
                    "khac",
                    "cung-quan-ngua",
                    poster("trien-lam-xe-co"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            28,
                            9,
                            480,
                            20,
                            List.of(
                                    new PriceSpec("GA", "Sàn thi đấu (vé đứng)", 120_000),
                                    new PriceSpec("KA", "Khán đài A", 80_000),
                                    new PriceSpec("KB", "Khán đài B", 70_000))))),
            new EventSpec(
                    "dem-thien-van",
                    "Đêm ngắm sao",
                    "Ngắm sao và tìm hiểu thiên văn cùng chuyên gia.",
                    """
                    Quan sát bầu trời bằng kính thiên văn, nghe giới thiệu về các chòm sao.

                    Chương trình phụ thuộc thời tiết; hoàn tiền nếu hủy do mưa.""",
                    "khac",
                    "quang-truong-2-4",
                    poster("dem-thien-van"),
                    PUBLISHED,
                    List.of(new SessionSpec(
                            13,
                            19,
                            180,
                            20,
                            List.of(
                                    new PriceSpec("VIP", "Khu VIP", 180_000),
                                    new PriceSpec("GA", "Khu phổ thông", 70_000))))));
}
