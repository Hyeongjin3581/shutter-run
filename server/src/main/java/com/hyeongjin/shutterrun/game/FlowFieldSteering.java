package com.hyeongjin.shutterrun.game;

/**
 * 흐름장으로 방향 정하기(설계 문서 6.4).
 * 1. 내 타일의 8방향 이웃 중 거리 값이 가장 작은(그리고 갈 수 있는) 칸을 고른다.
 * 2. 그 칸의 중심 쪽으로 간다.
 * 3. 가장 가까운 인간이 같은 타일이거나 바로 옆 타일이면 흐름장 대신 그 인간을 직접 향한다(마지막 접근을 매끄럽게).
 *
 * 바리케이드: 흐름장을 두 개 둔다.
 * - field: 바리케이드도 벽으로 본다. 돌아갈 길이 있으면 좀비는 바리케이드를 피해 돌아간다.
 * - bashField: 고정 벽만 본다. 바리케이드로 완전히 막혀 field로는 갈 수 없을 때 이것을 따라가며, 막히면 바리케이드를 때린다.
 * 둘 다 사람 위치가 바뀌거나 바리케이드가 생기고 없어질 때만 다시 계산하므로 비용은 BFS 두 번이다.
 */
public final class FlowFieldSteering implements ZombieSteering {

	private final Terrain terrain;
	private final FlowField field;
	private final FlowField bashField;
	private int[] sources = new int[0];

	public FlowFieldSteering(Terrain terrain) {
		this.terrain = terrain;
		this.field = new FlowField(terrain.map(), terrain);
		this.bashField = new FlowField(terrain.map(), terrain.map());
	}

	/** 바리케이드까지 벽으로 본 흐름장 */
	public FlowField field() {
		return field;
	}

	/** 고정 벽만 본 흐름장. 출현 위치를 고를 때도 쓴다(바리케이드로 막혀 있어도 언젠가 부수고 올 수 있으므로). */
	public FlowField bashField() {
		return bashField;
	}

	@Override
	public void prepare(World world) {
		int w = world.map().width();
		int count = 0;
		for (Human h : world.humans()) {
			if (h.isTargetable()) {
				count++;
			}
		}
		if (sources.length != count) {
			sources = new int[count];
		}
		int i = 0;
		for (Human h : world.humans()) {
			if (h.isTargetable()) {
				// 몸을 받치고 있는 칸(가장자리에 걸터 서 있으면 그 높은 칸). 지붕이 있는 맵에서는 겹까지
				int node;
				if (h.grounded || h.supportNode < 0 || Math.hypot(h.x - h.supportX, h.y - h.supportY) > 1.0) {
					node = world.supportNode(h, Rules.PLAYER_RADIUS);
					if (h.grounded) {
						h.supportNode = node;
						h.supportX = h.x;
						h.supportY = h.y;
					}
				} else {
					// 공중(제자리 점프): 뛰기 전에 서 있던 칸을 그대로 쓴다. 높은 층 가장자리에 걸터 서서 뛰어도
					// 좀비가 몸 중심 아래의 낮은 칸으로 몰려가지 않는다(1칸 넘게 벗어나면 정말 뛰어내린 것이다)
					node = h.supportNode;
				}
				sources[i++] = world.map().hasRoofs() ? node : node % (w * world.map().height());
			}
		}
		field.update(sources, terrain.version());
		bashField.update(sources, 0);
	}

	@Override
	public void desiredDirection(Zombie z, World world, double[] out) {
		out[0] = 0;
		out[1] = 0;
		int tiles = world.map().width() * world.map().height();
		int node = world.supportNode(z, Rules.ZOMBIE_RADIUS);
		boolean up = node >= tiles;
		int tile = up ? node - tiles : node;
		int tx = tile % world.map().width();
		int ty = tile / world.map().width();
		z.pathUpper = up;
		FlowField f = field;
		int here = f.distAt(tx, ty, up);
		if (here == FlowField.UNREACHABLE) {
			f = bashField;
			here = f.distAt(tx, ty, up);
			if (here == FlowField.UNREACHABLE) {
				return;
			}
		}

		if (here <= 1) {
			// 높이가 비슷한 사람만 직접 향한다. 난간 위·아래처럼 높이가 다른 사람은 흐름장(계단·상자)으로 간다.
			Human target = world.nearestReachableHuman(z.x, z.y, z.z);
			if (target != null) {
				z.pathUpper = onRoof(world.map(), target.x, target.y, target.z); // 지붕 위의 사람이면 지붕으로 뛰어오른다
				setToward(out, target.x - z.x, target.y - z.y);
				return;
			}
		}

		int best = here;
		int bx = tx;
		int by = ty;
		for (int d = 0; d < 8; d++) {
			int nx = tx + FlowField.DX[d];
			int ny = ty + FlowField.DY[d];
			if (f.layered()) {
				for (int layer = 0; layer < 2; layer++) {
					boolean nUp = layer == 1;
					if (!f.canStep(tx, ty, up, nx, ny, nUp)) {
						continue;
					}
					int nd = f.distAt(nx, ny, nUp);
					if (nd < best) {
						best = nd;
						bx = nx;
						by = ny;
						z.pathUpper = nUp;
					}
				}
				continue;
			}
			if (!f.canStep(tx, ty, nx, ny)) {
				continue;
			}
			int nd = f.distAt(nx, ny);
			if (nd < best) {
				best = nd;
				bx = nx;
				by = ny;
			}
		}
		setToward(out, bx + 0.5 - z.x, by + 0.5 - z.y);
	}

	/** 지붕이 있는 칸에서 지붕 위에 서 있는가(지붕 아래가 아니면 위 겹) */
	private static boolean onRoof(GameMap map, double x, double y, double z) {
		return map.hasRoofs() && map.roofAt((int) Math.floor(x), (int) Math.floor(y)) > 0 && !map.isUnder(x, y, z);
	}

	private static void setToward(double[] out, double dx, double dy) {
		double len = Math.hypot(dx, dy);
		if (len > 1e-9) {
			out[0] = dx / len;
			out[1] = dy / len;
		}
	}
}
