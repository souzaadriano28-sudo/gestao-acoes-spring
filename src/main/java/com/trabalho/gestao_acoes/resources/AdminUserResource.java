package com.trabalho.gestao_acoes.resources;

import com.trabalho.gestao_acoes.domains.dtos.AdminUserDTO;
import com.trabalho.gestao_acoes.domains.enums.AccountRole;
import com.trabalho.gestao_acoes.services.AdminUserService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Set;

@RestController
@RequestMapping("/admin/usuarios")
public class AdminUserResource {
    private final AdminUserService service;

    public AdminUserResource(AdminUserService service) {
        this.service = service;
    }

    @GetMapping
    public List<AdminUserDTO> list() {
        return service.list();
    }

    @GetMapping("/{id}")
    public AdminUserDTO get(@PathVariable Long id) {
        return service.get(id);
    }

    @PatchMapping("/{id}/status")
    public AdminUserDTO setEnabled(@PathVariable Long id, @Valid @RequestBody StatusRequest request) {
        return service.setEnabled(id, request.enabled());
    }

    @PutMapping("/{id}/papeis")
    public AdminUserDTO setRoles(@PathVariable Long id, @Valid @RequestBody RolesRequest request) {
        return service.setRoles(id, request.roles());
    }

    public record StatusRequest(@NotNull Boolean enabled) {}
    public record RolesRequest(@NotNull Set<@NotNull AccountRole> roles) {}
}
