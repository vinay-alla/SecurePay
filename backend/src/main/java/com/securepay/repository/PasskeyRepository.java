package com.securepay.repository;

import com.securepay.model.Passkey;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PasskeyRepository extends JpaRepository<Passkey, Long> {
    List<Passkey> findByUserIdOrderByIdAsc(Long userId);

    Optional<Passkey> findFirstByUserHandle(String userHandle);

    Optional<Passkey> findByCredentialId(String credentialId);
}
