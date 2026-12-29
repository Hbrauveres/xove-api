package dev.hbrauveres.xove.rooms;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface RoomPictureRepository extends JpaRepository<RoomPicture, UUID> {
}
