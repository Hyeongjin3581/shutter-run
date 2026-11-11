package com.hyeongjin.shutterrun.game;

/**
 * 흐름장으로 방향 정하기(설계 문서 6.4).
 * 1. 내 타일의 8방향 이웃 중 거리 값이 가장 작은(그리고 갈 수 있는) 칸을 고른다.
 * 2. 그 칸의 중심 쪽으로 간다.
 * 3. 가장 가까운 인간이 같은 타일이거나 바로 옆 타일이면 흐름장 대신 그 인간을 직접 향한다(마지막 접근을 매끄럽게).
 * 4. 인간에게 갈 수 없는 칸이면 멈춰 있는다.
 */
public final class FlowFieldSteering implements ZombieSteering {

	private final FlowField field;
	private int[] sources = new int[0];

	public FlowFieldSteering(GameMap map) {
		this.field = new FlowField(map);
	}

	public FlowField field() {
		return field;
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
				sources[i++] = (int) Math.floor(h.y) * w + (int) Math.floor(h.x);
			}
		}
		field.update(sources);
	}

	@Override
	public void desiredDirection(Zombie z, World world, double[] out) {
		out[0] = 0;
		out[1] = 0;
		int tx = (int) Math.floor(z.x);
		int ty = (int) Math.floor(z.y);
		int here = field.distAt(tx, ty);
		if (here == FlowField.UNREACHABLE) {
			return;
		}

		if (here <= 1) {
			Human target = world.nearestTargetableHuman(z.x, z.y);
			if (target != null) {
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
			if (!field.canStep(tx, ty, nx, ny)) {
				continue;
			}
			int nd = field.distAt(nx, ny);
			if (nd < best) {
				best = nd;
				bx = nx;
				by = ny;
			}
		}
		setToward(out, bx + 0.5 - z.x, by + 0.5 - z.y);
	}

	private static void setToward(double[] out, double dx, double dy) {
		double len = Math.hypot(dx, dy);
		if (len > 1e-9) {
			out[0] = dx / len;
			out[1] = dy / len;
		}
	}
}
