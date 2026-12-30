package com.crm.korean_pathway_crm.permission.dto;

import lombok.Getter;
import lombok.Setter;
import java.util.List;
import java.util.UUID;

@Getter
@Setter
public class RolePermissionsResponse {
    private UUID roleId;
    private Long version;
    private List<PermissionResponse> permissions;
}
