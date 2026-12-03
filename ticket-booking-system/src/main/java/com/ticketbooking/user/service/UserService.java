package com.ticketbooking.user.service;

import com.ticketbooking.common.exception.ResourceNotFoundException;
import com.ticketbooking.user.dto.UpdateUserRequest;
import com.ticketbooking.user.dto.UserProfileResponse;
import com.ticketbooking.user.entity.User;
import com.ticketbooking.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;

    @Transactional(readOnly = true)
    public UserProfileResponse getProfileByEmail(String email) {
        User user = findUserByEmail(email);
        return UserProfileResponse.fromEntity(user);
    }

    @Transactional
    public UserProfileResponse updateProfileByEmail(String email, UpdateUserRequest request) {
        User user = findUserByEmail(email);
        user.setFullName(request.fullName().trim());
        if (request.phone() != null) {
            user.setPhone(request.phone().trim());
        }
        User updated = userRepository.save(user);
        log.info("Updated profile for userId={}", updated.getId());
        return UserProfileResponse.fromEntity(updated);
    }

    private User findUserByEmail(String email) {
        return userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("User", email));
    }
}
