package com.hyeongjin.shutterrun.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.hyeongjin.shutterrun.room.Room;
import com.hyeongjin.shutterrun.room.RoomManager;

/**
 * 방 만들기와 방 확인. 방 코드는 링크로 공유해야 하므로 WebSocket보다 HTTP 응답으로 받는 게 자연스럽고,
 * 링크로 들어온 사람은 WebSocket을 열기 전에 방이 있는지 먼저 확인할 수 있다.
 */
@RestController
@RequestMapping("/api/rooms")
public class RoomController {

	private final RoomManager roomManager;

	public RoomController(RoomManager roomManager) {
		this.roomManager = roomManager;
	}

	public record CreatedRoom(String roomId) {
	}

	public record RoomInfo(String roomId, int players, int maxPlayers, String phase, boolean solo) {
	}

	public record ApiError(String code, String msg) {
	}

	/** solo=true면 싱글플레이용 혼자 방 */
	@PostMapping
	public ResponseEntity<CreatedRoom> create(@RequestParam(defaultValue = "false") boolean solo) {
		Room room = roomManager.create(solo);
		return ResponseEntity.status(HttpStatus.CREATED).body(new CreatedRoom(room.id()));
	}

	@GetMapping("/{code}")
	public ResponseEntity<?> get(@PathVariable String code) {
		return roomManager.find(code)
				.<ResponseEntity<?>>map(r -> ResponseEntity.ok(
						new RoomInfo(r.id(), r.playerCount(), r.capacity(), r.phase().name(), r.isSolo())))
				.orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND)
						.body(new ApiError("ROOM_NOT_FOUND", "방이 없거나 이미 닫혔습니다")));
	}

	@ExceptionHandler(RoomManager.TooManyRoomsException.class)
	public ResponseEntity<ApiError> tooManyRooms() {
		return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
				.body(new ApiError("TOO_MANY_ROOMS", "지금은 방이 너무 많습니다. 잠시 뒤 다시 시도해 주세요"));
	}
}
