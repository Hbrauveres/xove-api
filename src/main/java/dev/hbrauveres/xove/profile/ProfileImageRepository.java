package dev.hbrauveres.xove.profile;

import org.springframework.data.jpa.repository.JpaRepository;

interface ProfileImageRepository extends JpaRepository<ProfileImage, ProfileImage.Key> {
}
