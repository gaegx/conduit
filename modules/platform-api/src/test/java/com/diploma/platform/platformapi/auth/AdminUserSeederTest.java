package com.diploma.platform.platformapi.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
class AdminUserSeederTest {

    @Mock
    private UserRepository userRepository;

    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    @Test
    void insertsHashedAdminWhenUserMissing() {
        when(userRepository.findByUsername("admin")).thenReturn(Optional.empty());

        AdminUserSeeder seeder = new AdminUserSeeder(userRepository, passwordEncoder, "admin", "admin");
        seeder.run(null);

        ArgumentCaptor<String> hashCaptor = ArgumentCaptor.forClass(String.class);
        verify(userRepository).insert(any(UUID.class), eq("admin"), hashCaptor.capture());
        verify(userRepository, never()).updatePasswordHash(anyString(), anyString());

        String hash = hashCaptor.getValue();
        assertThat(hash).isNotEqualTo("admin");
        assertThat(passwordEncoder.matches("admin", hash)).isTrue();
    }

    @Test
    void doesNotOverwriteExistingAdminWhenPasswordMatches() {
        String existingHash = passwordEncoder.encode("admin");
        when(userRepository.findByUsername("admin"))
                .thenReturn(Optional.of(new UserAccount(UUID.randomUUID(), "admin", existingHash, null, null, null)));

        AdminUserSeeder seeder = new AdminUserSeeder(userRepository, passwordEncoder, "admin", "admin");
        seeder.run(null);

        verify(userRepository, never()).insert(any(UUID.class), anyString(), anyString());
        verify(userRepository, never()).updatePasswordHash(anyString(), anyString());
    }

    @Test
    void updatesHashWhenConfiguredPasswordDoesNotMatch() {
        String existingHash = passwordEncoder.encode("old-password");
        when(userRepository.findByUsername("admin"))
                .thenReturn(Optional.of(new UserAccount(UUID.randomUUID(), "admin", existingHash, null, null, null)));

        AdminUserSeeder seeder = new AdminUserSeeder(userRepository, passwordEncoder, "admin", "new-password");
        seeder.run(null);

        ArgumentCaptor<String> hashCaptor = ArgumentCaptor.forClass(String.class);
        verify(userRepository, never()).insert(any(UUID.class), anyString(), anyString());
        verify(userRepository).updatePasswordHash(eq("admin"), hashCaptor.capture());

        String updatedHash = hashCaptor.getValue();
        assertThat(updatedHash).isNotEqualTo(existingHash);
        assertThat(updatedHash).isNotEqualTo("new-password");
        assertThat(passwordEncoder.matches("new-password", updatedHash)).isTrue();
    }
}
