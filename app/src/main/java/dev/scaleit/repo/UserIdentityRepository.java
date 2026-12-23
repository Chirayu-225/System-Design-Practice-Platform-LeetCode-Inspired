package dev.scaleit.repo;

import dev.scaleit.domain.AuthProvider;
import dev.scaleit.domain.UserIdentity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface UserIdentityRepository extends JpaRepository<UserIdentity, Long> {

    Optional<UserIdentity> findByProviderAndSubject(AuthProvider provider, String subject);
}
