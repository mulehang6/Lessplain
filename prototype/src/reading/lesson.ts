import type { Point } from "./model";

export type Branch = {
  kind: "folder" | "file" | "chapter" | "section" | "step";
  title: string;
  first: number;
  count: number;
  children: Branch[];
};

// 数据保留文件夹、文件、章节和步骤。只有出现选择时才需要停下来。
const fanout = 5;
function branch(kind: Branch["kind"], title: string, children: Branch[]): Branch {
  const first = children[0].first;
  const count = children.reduce((n, item) => n + item.count, 0);
  if (children.length > fanout) {
    const buckets: Branch[] = [];
    const groups = Math.min(fanout, Math.ceil(children.length / fanout));
    for (let g = 0; g < groups; g++) {
      const i = Math.floor(children.length * g / groups);
      const part = children.slice(i, Math.floor(children.length * (g + 1) / groups));
      const last = part[part.length - 1];
      const name = children[0].kind === "step"
        ? "步骤 " + (part[0].first + 1) + "–" + (last.first + 1)
        : part[0].title + " … " + last.title;
      buckets.push(branch("section", name, part));
    }
    children = buckets;
  }
  return {kind, title, first, count, children};
}

export function lessonTree(lesson: NonNullable<Point["lesson"]>) {
  const files: Branch[] = [];
  let first = 0;
  for (const chapter of lesson.chapters) {
    const steps = chapter.steps.map(([, title]): Branch =>
      ({title, first: first++, count: 1, kind: "step", children: []}));
    const group = branch("chapter", chapter.title, steps);
    if (!chapter.file) {
      files.push(group);
      continue;
    }
    const last = files.at(-1);
    if (last?.kind === "file" && last.title === chapter.file) {
      last.children.push(group);
      last.count += group.count;
    } else {
      files.push(branch("file", chapter.file, [group]));
    }
  }
  const children = files.map(f => f.kind === "file" ? branch(f.kind, f.title, f.children) : f);
  return branch("folder", lesson.folder, children);
}

export function containsStep(item: Branch, step: number) {
  return item.first <= step && step < item.first + item.count;
}

// 编辑器的上一步、下一步只给出全篇序号，由它找回对应分支。
export function lessonPath(root: Branch, step: number): Branch[] {
  const path: Branch[] = [];
  let current = root;
  while (current.kind !== "step") {
    const next = current.children.find(item => containsStep(item, step));
    if (!next) throw new RangeError("讲解点超出教程范围");
    if (current.children.length > 1 || next.kind === "step") path.push(current);
    current = next;
  }
  return path;
}
