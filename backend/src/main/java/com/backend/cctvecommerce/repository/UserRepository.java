package com.backend.cctvecommerce.repository;
import com.backend.cctvecommerce.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface UserRepository
        extends JpaRepository<User, Long> {

    User findByEmail(String email);
    User findByEmailIgnoreCase(String email);
    List<User> findAllByEmailIgnoreCase(String email);
}
