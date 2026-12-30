package com.crm.korean_pathway_crm.exception;

import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public enum ErrorCode {
    UNCATEGORIZED_EXCEPTION(9999, "Lỗi không xác định", HttpStatus.INTERNAL_SERVER_ERROR),

    USERNAME_ALREADY_EXISTS(1001, "Tên đăng nhập đã tồn tại", HttpStatus.CONFLICT),
    EMAIL_ALREADY_EXISTS(1002, "Email đã tồn tại", HttpStatus.CONFLICT),
    USER_NOT_FOUND(1003, "Không tìm thấy người dùng", HttpStatus.NOT_FOUND),
    PASSWORD_CONFIRMATION_MISMATCH(1004, "Mật khẩu xác nhận không khớp", HttpStatus.BAD_REQUEST),
    OLD_PASSWORD_INCORRECT(1013, "Mật khẩu cũ không chính xác", HttpStatus.BAD_REQUEST),
    AUTHENTICATED_USER_NOT_FOUND(1005, "Không xác định được người dùng đang đăng nhập", HttpStatus.UNAUTHORIZED),
    USER_PHONE_EXISTED(1007, "Số điện thoại đã tồn tại", HttpStatus.CONFLICT),
    ACCESS_DENIED(1006, "Bạn không có quyền", HttpStatus.FORBIDDEN),
    AUTHENTICATION_FAILED(1008, "Tên đăng nhập hoặc mật khẩu không đúng", HttpStatus.UNAUTHORIZED),
    INVALID_REFRESH_TOKEN(1009, "Refresh token không hợp lệ, đã hết hạn hoặc đã bị thu hồi", HttpStatus.UNAUTHORIZED),
    INVALID_REQUEST(1010, "Dữ liệu yêu cầu không hợp lệ", HttpStatus.BAD_REQUEST),
    INVALID_ACCESS_TOKEN(1011, "Phiên đăng nhập không hợp lệ hoặc đã hết hạn", HttpStatus.UNAUTHORIZED),
    CANNOT_DEACTIVATE_SELF(1012, "Không thể tự vô hiệu hóa tài khoản đang đăng nhập", HttpStatus.CONFLICT),
    LAST_ACTIVE_ADMIN_REQUIRED(1014, "Phải duy trì ít nhất một quản trị viên hệ thống đang hoạt động", HttpStatus.CONFLICT),

    ROLE_NOT_FOUND(2001, "Không tìm thấy vai trò", HttpStatus.NOT_FOUND),
    ROLE_INACTIVE(2002, "Không thể gán vai trò đang ngừng hoạt động", HttpStatus.CONFLICT),
    ROLE_IN_USE(2003, "Không thể xóa vai trò đang được sử dụng hoặc có dữ liệu liên kết", HttpStatus.CONFLICT),
    ROLE_CODE_ALREADY_EXISTS(2004, "Mã vai trò đã tồn tại", HttpStatus.CONFLICT),
    SYSTEM_ROLE_PROTECTED(2005, "Không thể xóa hoặc ngừng hoạt động vai trò hệ thống", HttpStatus.CONFLICT),
    ROLE_CODE_IMMUTABLE(2006, "Không thể thay đổi mã vai trò đã tạo", HttpStatus.CONFLICT),
    SYSTEM_ADMIN_PERMISSIONS_PROTECTED(2007, "Không được thay đổi bộ quyền của vai trò quản trị hệ thống", HttpStatus.CONFLICT),

    PERMISSION_CODE_NOT_FOUND(3001, "Một hoặc nhiều mã quyền không tồn tại", HttpStatus.BAD_REQUEST),

    PERSON_NOT_FOUND(4001, "Không tìm thấy người liên hệ", HttpStatus.NOT_FOUND),
    LEAD_SOURCE_NOT_FOUND(4002, "Không tìm thấy nguồn Lead đang hoạt động", HttpStatus.NOT_FOUND),
    LEAD_PIPELINE_NOT_CONFIGURED(4003, "Chưa cấu hình pipeline mặc định cho Lead", HttpStatus.INTERNAL_SERVER_ERROR),
    LEAD_INITIAL_STAGE_NOT_CONFIGURED(4004, "Chưa cấu hình giai đoạn đầu cho Lead", HttpStatus.INTERNAL_SERVER_ERROR),
    INVALID_PHONE(4005, "Số điện thoại không hợp lệ", HttpStatus.BAD_REQUEST),
    PERSON_CONFIRMATION_REQUIRED(4006, "Cần xác nhận người liên hệ trùng tên và số điện thoại", HttpStatus.CONFLICT),
    PERSON_CONFIRMATION_INVALID(4007, "Lựa chọn xác nhận người liên hệ không hợp lệ", HttpStatus.BAD_REQUEST),
    LEAD_NOT_FOUND(4010, "Không tìm thấy Lead", HttpStatus.NOT_FOUND),
    LEAD_NOT_MODIFIABLE(4011, "Chỉ có thể cập nhật Lead đang mở", HttpStatus.CONFLICT),
    LEAD_ALREADY_OPEN(4012, "Người liên hệ đã có Lead đang mở", HttpStatus.CONFLICT),
    PERSON_ALREADY_CUSTOMER(4013, "Người liên hệ đã là khách hàng", HttpStatus.CONFLICT),
    LEAD_ASSIGNEE_INELIGIBLE(4014, "Người được giao phải là counselor đang hoạt động", HttpStatus.CONFLICT),
    LEAD_ACTIVITY_NOT_ALLOWED(4015, "Chỉ có thể ghi tương tác cho Lead đang mở", HttpStatus.CONFLICT),

    LEAD_STAGE_UNAVAILABLE(4016, "Stage phải đang hoạt động, thuộc đúng pipeline và chưa kết thúc", HttpStatus.CONFLICT),
    LEAD_PIPELINE_UNAVAILABLE(4017, "Pipeline của Lead không khả dụng", HttpStatus.CONFLICT),
    LEAD_CONVERSION_CONFLICT(4018, "Lead đã được chuyển đổi hoặc yêu cầu gửi lại không khớp", HttpStatus.CONFLICT),
    LEAD_CONVERSION_STAGE_UNAVAILABLE(4019, "Chưa cấu hình stage WON đang hoạt động cho pipeline của Lead", HttpStatus.CONFLICT),
    CONTRACT_NUMBER_ALREADY_EXISTS(5001, "Số hợp đồng đã được sử dụng", HttpStatus.CONFLICT),
    CONTRACT_SIGNED_AT_INVALID(5002, "Thời điểm ký hợp đồng không được nằm trong tương lai", HttpStatus.BAD_REQUEST),

    CUSTOMER_NOT_FOUND(6001, "Không tìm thấy khách hàng", HttpStatus.NOT_FOUND),
    CUSTOMER_NOT_ELIGIBLE_FOR_PROFILE(6002, "Chỉ có thể mở hồ sơ cho khách hàng đang hoạt động", HttpStatus.CONFLICT),

    PROFILE_PIPELINE_NOT_CONFIGURED(7001, "Chưa cấu hình pipeline mặc định cho hồ sơ du học", HttpStatus.INTERNAL_SERVER_ERROR),
    PROFILE_INITIAL_STAGE_NOT_CONFIGURED(7002, "Chưa cấu hình giai đoạn đầu cho hồ sơ du học", HttpStatus.INTERNAL_SERVER_ERROR),
    VISA_TYPE_UNAVAILABLE(7003, "Loại visa không tồn tại hoặc đã ngừng hoạt động", HttpStatus.BAD_REQUEST),
    PROFILE_NOT_FOUND(7004, "Không tìm thấy hồ sơ du học", HttpStatus.NOT_FOUND),
    PROFILE_NOT_MODIFIABLE(7005, "Chỉ có thể chuyển giai đoạn hồ sơ đang mở", HttpStatus.CONFLICT),
    PROFILE_STAGE_UNAVAILABLE(7006, "Giai đoạn phải đang hoạt động, thuộc đúng pipeline hồ sơ và chưa kết thúc", HttpStatus.CONFLICT),
    PROFILE_PIPELINE_UNAVAILABLE(7007, "Pipeline của hồ sơ không khả dụng", HttpStatus.CONFLICT),
    PROFILE_STATUS_TRANSITION_NOT_ALLOWED(7008, "Chỉ hỗ trợ tạm dừng và tiếp tục hồ sơ chưa kết thúc", HttpStatus.CONFLICT),
    PROFILE_HOLD_REASON_REQUIRED(7009, "Cần nhập lý do tạm dừng hồ sơ", HttpStatus.BAD_REQUEST),
    PROFILE_CANCEL_NOT_ALLOWED(7010, "Chỉ được hủy hồ sơ đang xử lý hoặc tạm dừng", HttpStatus.CONFLICT),
    PROFILE_CANCEL_STAGE_UNAVAILABLE(7011, "Giai đoạn hủy của pipeline hồ sơ chưa được cấu hình hợp lệ", HttpStatus.CONFLICT),
    PROFILE_COMPLETE_NOT_ALLOWED(7012, "Chỉ được hoàn tất hồ sơ đang mở; hồ sơ tạm dừng cần tiếp tục xử lý trước", HttpStatus.CONFLICT),
    PROFILE_COMPLETE_STAGE_UNAVAILABLE(7013, "Giai đoạn đã bay của pipeline hồ sơ chưa được cấu hình hợp lệ", HttpStatus.CONFLICT),

    RESOURCE_NOT_FOUND(9000, "Không tìm thấy tài nguyên yêu cầu", HttpStatus.NOT_FOUND),
    METHOD_NOT_ALLOWED(9001, "Phương thức HTTP không được hỗ trợ", HttpStatus.METHOD_NOT_ALLOWED),
    UNSUPPORTED_MEDIA_TYPE(9002, "Định dạng dữ liệu gửi lên không được hỗ trợ", HttpStatus.UNSUPPORTED_MEDIA_TYPE),
    INVALID_PARAMETER(9003, "Tham số yêu cầu không đúng định dạng", HttpStatus.BAD_REQUEST),
    MISSING_PARAMETER(9004, "Thiếu tham số bắt buộc", HttpStatus.BAD_REQUEST),
    DATA_CONFLICT(9005, "Dữ liệu bị trùng hoặc vi phạm ràng buộc liên kết", HttpStatus.CONFLICT),
    CONCURRENT_MODIFICATION(9006, "Dữ liệu đã thay đổi hoặc đang được cập nhật, vui lòng tải lại và kiểm tra trước khi lưu", HttpStatus.CONFLICT),
    FILE_TOO_LARGE(9007, "Tệp tải lên vượt quá dung lượng cho phép", HttpStatus.PAYLOAD_TOO_LARGE),
    DATABASE_UNAVAILABLE(9008, "Tạm thời không thể truy cập dữ liệu, vui lòng thử lại sau", HttpStatus.SERVICE_UNAVAILABLE),
    RESPONSE_TYPE_NOT_ACCEPTABLE(9009, "Không thể trả về định dạng dữ liệu được yêu cầu", HttpStatus.NOT_ACCEPTABLE),
    LOGIN_RATE_LIMIT_EXCEEDED(9010, "Bạn đã gửi quá nhiều yêu cầu đăng nhập, vui lòng thử lại sau", HttpStatus.TOO_MANY_REQUESTS),
    LOGIN_RATE_LIMIT_UNAVAILABLE(9011, "Tạm thời không thể kiểm tra giới hạn đăng nhập, vui lòng thử lại sau", HttpStatus.SERVICE_UNAVAILABLE),
    INVALID_LEAD_DASHBOARD_RANGE(9012, "Khoảng ngày thống kê phải hợp lệ và không vượt quá 366 ngày", HttpStatus.BAD_REQUEST);

    private final int code;
    private final String message;
    private final HttpStatus httpStatus;

    ErrorCode(int code, String message, HttpStatus httpStatus) {
        this.code = code;
        this.message = message;
        this.httpStatus = httpStatus;
    }
}
