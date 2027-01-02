/** Line icons drawn on a 24px grid, 1.7 stroke. */
const P: Record<string, string> = {
  menu: "M4 6h16M4 12h16M4 18h16", back: "M15 5l-7 7 7 7", search: "M10.5 4a6.5 6.5 0 1 0 0 13 6.5 6.5 0 0 0 0-13zM15.3 15.3L20 20",
  more: "M12 5v.01M12 12v.01M12 19v.01", close: "M6 6l12 12M18 6L6 18", check: "M5 12.5l4.5 4.5L19 7.5", down: "M6 9l6 6 6-6",
  star: "M12 3.8l2.5 5.2 5.7.8-4.1 4 1 5.7-5.1-2.7-5.1 2.7 1-5.7-4.1-4 5.7-.8z",
  trash: "M4.5 7h15M9.5 7V4.5h5V7M6.5 7l.8 12.5h9.4L17.5 7M10.2 10.5v5.5M13.8 10.5v5.5",
  folder: "M3.5 18.5v-13h6l2 2.5h9v10.5z", move: "M3.5 18.5v-13h6l2 2.5h9v10.5zM9 13.5h6M12.8 11l2.5 2.5-2.5 2.5",
  notes: "M7 3.5h11.5v17H7zM5 7h3.5M5 12h3.5M5 17h3.5M11.5 8h4", plus: "M12 5v14M5 12h14",
  read: "M12 6.5C10 5 7 4.8 3.5 5v13c3.500-.2 6.500 0 8.500 1.500 2-1.500 5-1.700 8.500-1.500V5C17 4.800 14 5 12 6.500zM12 6.500v13",
  todo: "M4.500 4.500h15v15h-15zM8.500 12l2.500 2.500 4.700-5", undo: "M8.500 5L4.500 9l4 4M4.500 9H15a4.500 4.500 0 0 1 0 9h-3",
  redo: "M15.500 5l4 4-4 4M19.500 9H9a4.500 4.500 0 0 0 0 9h3", ul: "M9.500 6.500H20M9.500 12H20M9.500 17.500H20M4.500 6.500v.01M4.500 12v.01M4.500 17.500v.01",
  ol: "M10 6.500h10M10 12h10M10 17.500h10M4 5l1.500-.8v4.600M3.800 14.800c.6-1.300 2.700-1 2.500.4-.1.900-1.500 1.800-2.500 3h2.700",
  left: "M4 6h16M4 12h10M4 18h13", center: "M4 6h16M7 12h10M5.500 18h13", right: "M4 6h16M10 12h10M7 18h13",
  image: "M4 5h16v14H4zM4 16l4.500-4.500 4 4 2.500-2.500 5 5M15.500 9v.01", print: "M7 9V4h10v5M7 17H4V9h16v8h-3M7 14h10v6H7z",
  copy: "M8.500 8.500h11v11h-11zM15.500 8.500v-4h-11v11h4", save: "M12 4v11M7.500 10.500L12 15l4.500-4.500M5 19.500h14", restore: "M4 12a8 8 0 1 0 2.500-5.800M4 4v4.500h4.500",
  bag: "M5 8.500h14v11H5zM9 8.500V5h6v3.500M9 12v4M15 12v4", van: "M2.500 16.500v-10h11.500v10M14 9.500h4l3.500 3.700v3.300H19.500M15.500 16.500H9M5 16.500H2.500M5 16.500a2 2 0 1 0 4 0 2 2 0 1 0-4 0M15.500 16.500a2 2 0 1 0 4 0 2 2 0 1 0-4 0",
  cart: "M3 4.500h2.500l2.300 10.500h9.700l2-7.500H6.300M9 19v.01M16.500 19v.01", box: "M4 8l8-4 8 4v8.500l-8 4-8-4zM4 8l8 4 8-4M12 12v8.500", pen: "M5 19l1-4L16 5l3 3L9 18z",
  filter: "M4 6h16M7 12h10M10 18h4",
  tag: "M4 4h8l8 8-8 8-8-8zM8 8v.01", palette: "M12 4a8 8 0 1 0 0 16c1.500 0 1.800-1 1.300-2-.7-1.500.3-2.500 1.700-2.500h2c2 0 3-1.500 3-3.500 0-4.500-3.500-8-8-8zM8 11v.01M11 7.800v.01M15 8.500v.01",
};
export default function Icon({ name, size = 24, fill = false }: { name: string; size?: number; fill?: boolean }) {
  const dots = name === "more";
  return (
    <svg width={size} height={size} viewBox="0 0 24 24" fill={fill ? "currentColor" : "none"} stroke="currentColor"
      strokeWidth={dots ? 3 : 1.7} strokeLinecap="round" strokeLinejoin="round" aria-hidden>
      <path d={P[name]} />
    </svg>
  );
}
