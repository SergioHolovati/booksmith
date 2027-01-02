// Ornamentos de canto em traço fino (01/01/2027): desenhos originais do Booksmith, em SVG 500x500 com o canto em
// cima à esquerda (o "tl"). Cada desenho tem um braço (ao longo da borda de cima) que é espelhado na diagonal para
// virar o braço da esquerda, e um motivo no canto. Traço de 5 px: ~0,14 mm (0,4 pt) no PDF com 14 mm, acima do mínimo da gráfica (0,25 pt).

const INK = '#2b2b2b';
const W = 5;

const cubic = (p0, p1, p2, p3, t) => {
  const u = 1 - t;
  return [0, 1].map((i) => u * u * u * p0[i] + 3 * u * u * t * p1[i] + 3 * u * t * t * p2[i] + t * t * t * p3[i]);
};
const angleAt = (p0, p1, p2, p3, t) => {
  const a = cubic(p0, p1, p2, p3, Math.max(0, t - 0.01));
  const b = cubic(p0, p1, p2, p3, Math.min(1, t + 0.01));
  return (Math.atan2(b[1] - a[1], b[0] - a[0]) * 180) / Math.PI;
};

/** Folha vazada (só o contorno) com a nervura, saindo do ponto (x, y) no ângulo dado. */
const leaf = (x, y, angle, length, width) =>
  `<g transform="translate(${x} ${y}) rotate(${angle})"><path d="M0 0 Q ${length / 2} ${-width} ${length} 0 Q ${length / 2} ${width} 0 0 Z"/>` +
  `<path d="M${length * 0.12} 0 L ${length * 0.78} 0" stroke-width="${W * 0.7}"/></g>`;

const mirror = (arm) => `<g>${arm}</g><g transform="matrix(0 1 1 0 0 0)">${arm}</g>`;

export const DESENHOS = {
  /** Filigrana: volutas e espirais finas, um ponto na ponta de cada braço. */
  filigree: () => {
    const arm = [
      '<path d="M30 30 C 110 18, 150 74, 232 54 C 300 38, 360 22, 466 34"/>',
      '<path d="M168 62 C 180 108, 246 116, 254 84 C 259 61, 233 52, 222 68 C 215 80, 229 90, 237 79"/>',
      '<path d="M350 27 C 356 4, 394 2, 396 19 C 398 31, 382 33, 380 24"/>',
      `<circle cx="476" cy="35" r="6" fill="${INK}" stroke="none"/>`,
      '<path d="M30 30 C 70 34, 118 44, 124 66 C 128 84, 108 90, 102 78 C 97 68, 108 62, 114 68"/>',
    ].join('');
    return mirror(arm) + `<circle cx="30" cy="30" r="7" fill="${INK}" stroke="none"/>`;
  },

  /** Ramo fino: um caule que acompanha a borda com folhas vazadas, alternando os lados, e um botão no canto. */
  vine: () => {
    const c = [[38, 38], [150, 56], [290, 18], [468, 40]];
    let arm = `<path d="M${c[0]} C ${c[1]}, ${c[2]}, ${c[3]}"/>`;
    [0.2, 0.36, 0.52, 0.68, 0.84].forEach((t, i) => {
      const [x, y] = cubic(...c, t);
      const side = i % 2 === 0 ? -1 : 1;
      arm += leaf(x, y, angleAt(...c, t) + side * 38, 62 - i * 6, 17 - i);
    });
    const [ex, ey] = cubic(...c, 1);
    arm += `<path d="M${ex} ${ey} c 10 -4, 16 -16, 8 -22 c -8 -5, -16 4, -10 10"/>`;
    const bud = [0, 72, 144, 216, 288]
      .map((a) => `<g transform="translate(40 40) rotate(${a + 45})"><path d="M0 0 Q 10 -12 0 -28 Q -10 -12 0 0 Z"/></g>`)
      .join('');
    return mirror(arm) + bud + `<circle cx="40" cy="40" r="5" fill="${INK}" stroke="none"/>`;
  },

  /** Arabesco: um chicote em S que se enrola no meio de cada braço, pontinhos até a ponta e um losango no canto. */
  arabesque: () => {
    const arm = [
      '<path d="M66 40 C 160 40, 186 100, 262 82 C 322 68, 304 22, 274 30 C 252 37, 262 60, 281 53"/>',
      '<path d="M262 82 C 322 96, 360 60, 404 52"/>',
      `<circle cx="428" cy="49" r="6" fill="${INK}" stroke="none"/>`,
      `<circle cx="450" cy="47" r="5" fill="${INK}" stroke="none"/>`,
      `<circle cx="469" cy="46" r="4" fill="${INK}" stroke="none"/>`,
    ].join('');
    const diamond = '<path d="M40 10 L 70 40 L 40 70 L 10 40 Z"/><path d="M40 26 L 54 40 L 40 54 L 26 40 Z"/>';
    return mirror(arm) + diamond;
  },
};

/** Transformação de cada canto do PDF a partir do desenho de cima à esquerda. */
export const CANTOS = {
  tl: '',
  tr: 'matrix(-1 0 0 1 500 0)',
  bl: 'matrix(1 0 0 -1 0 500)',
  br: 'matrix(-1 0 0 -1 500 500)',
};

export function svg(nome, canto = 'tl') {
  return `<svg xmlns="http://www.w3.org/2000/svg" width="500" height="500" viewBox="0 0 500 500">` +
    `<g transform="${CANTOS[canto]}" fill="none" stroke="${INK}" stroke-width="${W}" stroke-linecap="round" stroke-linejoin="round">` +
    `${DESENHOS[nome]()}</g></svg>`;
}
