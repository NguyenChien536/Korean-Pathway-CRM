package com.crm.korean_pathway_crm.customer.security;

import com.crm.korean_pathway_crm.customer.entity.Customer;
import com.crm.korean_pathway_crm.exception.AppException;
import com.crm.korean_pathway_crm.exception.ErrorCode;
import com.crm.korean_pathway_crm.role.enums.SystemRoleCode;
import com.crm.korean_pathway_crm.user.entity.User;
import org.springframework.stereotype.Component;

@Component
public class CustomerAccessPolicy {
    public boolean canAccessAll(User actor) {
        if (actor == null || actor.getRole() == null) {
            return false;
        }
        String roleCode = actor.getRole().getCode();
        return SystemRoleCode.SYSTEM_ADMIN.name().equals(roleCode)
                || SystemRoleCode.MANAGER.name().equals(roleCode);
    }

    public void ensureAccessible(Customer customer, User actor) {
        if (actor == null || actor.getId() == null) {
            throw new AppException(ErrorCode.ACCESS_DENIED);
        }
        if (customer == null || (!canAccessAll(actor) && !actor.getId().equals(customer.getAssignedTo()))) {
            // Trả cùng lỗi với ID không tồn tại để không lộ Customer của counselor khác.
            throw new AppException(ErrorCode.CUSTOMER_NOT_FOUND);
        }
    }
}
