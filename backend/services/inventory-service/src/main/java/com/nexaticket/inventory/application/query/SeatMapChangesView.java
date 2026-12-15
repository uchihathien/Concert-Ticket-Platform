// SPDX-License-Identifier: UNLICENSED
package com.nexaticket.inventory.application.query;

import java.util.List;
import java.util.UUID;

/**
 * Phần thay đổi của sơ đồ chỗ kể từ version client đang có — {@code GET /v1/sessions/{id}/seats/changes?since=V}.
 *
 * <p>Client gộp vào bản đầy đủ đã tải ({@link SeatMapView}): thay từng chỗ theo {@code id}, thay {@code standingZones}
 * nếu khác {@code null}, rồi lấy {@code availabilityVersion} mới làm {@code since} cho lần sau.
 *
 * @param seats chỗ ngồi đã đổi (trạng thái, giá hoặc toạ độ), đủ mọi trường như trong bản đầy đủ. Có thể lặp lại
 *     chỗ client đã có — gộp theo id nên vô hại
 * @param standingZones tóm tắt vé đứng, chỉ có khi có đơn vị vé đứng đổi; {@code null} = giữ nguyên bản đang có
 * @param purchaseAllowance như {@link SeatMapView#purchaseAllowance()}: chỉ có khi đã đăng nhập
 * @param resync {@code true} khi {@code since} lớn hơn version hiện tại (dữ liệu bị dựng lại, client giữ version lạ):
 *     client phải tải lại bản đầy đủ; các trường khác rỗng
 */
public record SeatMapChangesView(
        UUID eventSessionId,
        long availabilityVersion,
        boolean resync,
        List<SeatMapView.Seat> seats,
        List<SeatMapView.StandingZone> standingZones,
        SeatMapView.PurchaseAllowance purchaseAllowance) {}
