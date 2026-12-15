import { pasteboard } from '@kit.BasicServicesKit';
import { LengthMetrics } from '@kit.ArkUI';
import { Block, Run, parseReply } from './markdown';
import { Formula, Mark, MathPart, inlineMath, mathText, typeset } from './math';

@Component
export struct CopyText {
  @Prop value: string = '';
  @Prop label: string = '复制';
  @Prop inverse: boolean = false;

  private async copy(): Promise<void> {
    let message = '已复制到本机';
    try {
      const data = pasteboard.createData(pasteboard.MIMETYPE_TEXT_PLAIN, this.value);
      const property = data.getProperty();
      property.shareOption = pasteboard.ShareOption.LOCALDEVICE;
      data.setProperty(property);
      await pasteboard.getSystemPasteboard().setData(data);
    } catch {
      message = '复制失败，请尝试长按选取';
    }
    try {
      this.getUIContext().getPromptAction().showToast({ message });
    } catch {
      // The reply may have been closed while the clipboard operation was pending.
    }
  }

  build() {
    Row({ space: 5 }) {
      Image($r('app.media.copy_text')).width(15).height(15)
        .fillColor(this.inverse ? '#D8E9E6' : $r('app.color.muted'))
      Text(this.label).fontSize(13).fontColor(this.inverse ? '#D8E9E6' : $r('app.color.muted'))
    }.height(34).padding({ left: 7, right: 7 }).onClick(() => { this.copy(); })
  }
}

// Native glyph positions and rules. Measure in the same VP size as each Text node.
@Component
struct Equation {
  @Prop source: string = '';
  @State private box: Formula = { width: 0, height: 0, marks: [] };

  aboutToAppear(): void {
    try {
      const ui = this.getUIContext();
      const measure = ui.getMeasureUtils();
      this.box = typeset(this.source, (s: string, size: number): number =>
        ui.px2vp(measure.measureText({ textContent: s, fontFamily: 'serif', fontSize: size + 'vp' })));
    } catch {
      // Unusually large or deeply nested input stays selectable as text.
    }
  }

  build() {
    Column() {
      if (this.box.marks.length) {
        Scroll() {
          Stack({ alignContent: Alignment.TopStart }) {
            ForEach(this.box.marks, (mark: Mark) => {
              if (mark.text) {
                Text(mark.text).fontFamily('serif').fontSize(mark.size + 'vp')
                  .lineHeight(mark.size * 1.25 + 'vp').fontColor($r('app.color.ink'))
                  .maxLines(1).scale({ x: 1, y: mark.stretch || 1 })
                  .position({ x: mark.x, y: mark.y - mark.size * 0.96 })
              } else {
                Row().width(mark.width).height(mark.size).backgroundColor($r('app.color.ink'))
                  .position({ x: mark.x, y: mark.y })
              }
            }, (_m: Mark, i: number) => i.toString())
          }.width(this.box.width).height(this.box.height).accessibilityGroup(true)
            .accessibilityText(mathText(this.source))
        }.width('100%').scrollable(ScrollDirection.Horizontal).align(Alignment.Start)
      } else {
        Text(mathText(this.source)).fontSize(16).lineHeight(25).fontColor($r('app.color.ink'))
          .copyOption(CopyOptions.LocalDevice)
      }
      CopyText({ value: this.source, label: '复制公式' })
    }.width('100%').alignItems(HorizontalAlign.End).padding({ top: 10, left: 8, right: 8, bottom: 1 })
      .backgroundColor($r('app.color.card')).borderRadius(14).border({ width: 1, color: $r('app.color.line') })
  }
}

@Component
export struct ReplyView {
  @Prop @Watch('refresh') value: string = '';
  @State private blocks: Block[] = [];

  aboutToAppear(): void {
    this.refresh();
  }

  private refresh(): void {
    this.blocks = parseReply(this.value);
  }

  @Builder
  private rich(runs: Run[], size: number, heavy: boolean, alignment: string) {
    Text() {
      ForEach(runs, (r: Run) => {
        if (r.style === 'math') {
          ForEach(inlineMath(r.text), (p: MathPart) => {
            Span(p.text).fontFamily('serif').fontSize(p.offset ? size * 0.76 : size)
              .fontColor($r('app.color.ink')).baselineOffset(LengthMetrics.fp(p.offset))
              .fontWeight(heavy || r.strong ? FontWeight.Bold : FontWeight.Regular)
          }, (_p: MathPart, j: number) => j.toString())
        } else {
          Span(r.text).fontFamily(r.style === 'code' ? 'monospace' : 'HarmonyOS Sans')
            .fontSize(r.style === 'code' ? size - 1 : size)
            .fontWeight(heavy || r.strong ? FontWeight.Bold : FontWeight.Regular)
            .fontStyle(r.style === 'em' ? FontStyle.Italic : FontStyle.Normal)
            .textBackgroundStyle({ color: r.style === 'code' ? $r('app.color.code_bg') : Color.Transparent, radius: 4 })
            .fontColor(r.style === 'code' || r.style === 'link' ? $r('app.color.accent') : $r('app.color.ink'))
            .decoration({ type: r.style === 'strike' ? TextDecorationType.LineThrough :
              r.style === 'link' ? TextDecorationType.Underline : TextDecorationType.None })
        }
      }, (_r: Run, i: number) => i.toString())
    }.width('100%').lineHeight(size + (size < 16 ? 8 : 10)).fontSize(size)
      .textAlign(alignment === 'right' ? TextAlign.End : alignment === 'center' ? TextAlign.Center : TextAlign.Start)
      .copyOption(CopyOptions.LocalDevice)
  }

  @Builder
  private table(b: Block) {
    Scroll() {
      Column() {
        ForEach(b.rows, (row: Run[][], i: number) => {
          Row() {
            ForEach(row, (cell: Run[], j: number) => {
              Column() {
                this.rich(cell, 14, i === 0, b.align[j])
              }.width(b.widths[j]).padding(10)
            }, (_c: Run[], j: number) => j.toString())
          }.alignItems(VerticalAlign.Top)
            .backgroundColor(i === 0 ? $r('app.color.tint') : i % 2 ? $r('app.color.card') : $r('app.color.paper'))
          if (i < b.rows.length - 1) {
            Divider().color($r('app.color.line')).width(b.widths.reduce((a: number, n: number) => a + n, 0))
          }
        }, (_row: Run[][], i: number) => i.toString())
      }
    }.scrollable(ScrollDirection.Horizontal).align(Alignment.Start).constraintSize({ maxWidth: '100%' })
      .borderRadius(13).border({ width: 1, color: $r('app.color.line') }).clip(true)
  }

  @Builder
  private code(b: Block) {
    Column() {
      Row() {
        Text(b.label).fontSize(13).fontFamily('monospace').fontWeight(FontWeight.Medium)
          .fontColor('#96E6C7').layoutWeight(1).maxLines(1).textOverflow({ overflow: TextOverflow.Ellipsis })
        CopyText({ value: b.body, inverse: true, label: '复制代码' })
      }.width('100%').height(39).padding({ left: 14, right: 6 }).backgroundColor('#223835')
      Scroll() {
        Text(b.body).fontSize(14).lineHeight(22).fontFamily('monospace').fontColor('#EFF8F4')
          .copyOption(CopyOptions.LocalDevice).padding(14)
      }.scrollable(ScrollDirection.Horizontal).align(Alignment.Start).width('100%')
    }.width('100%').backgroundColor('#132522').borderRadius(15).clip(true)
  }

  @Builder
  private block(b: Block) {
    if (b.kind === 'title') {
      Column() {
        this.rich(b.runs, b.level < 2 ? 22 : b.level === 2 ? 20 : 17, true, '')
      }.width('100%').margin({ top: 6 })
    } else if (b.kind === 'divider') {
      Divider().color($r('app.color.line')).margin({ top: 7, bottom: 3 })
    } else if (b.kind === 'code') {
      this.code(b)
    } else if (b.kind === 'math') {
      Equation({ source: b.body })
    } else if (b.kind === 'pending') {
      Text(mathText(b.body)).fontSize(16).lineHeight(25).fontColor($r('app.color.muted'))
    } else if (b.kind === 'table') {
      this.table(b)
    } else if (b.kind === 'quote') {
      Column() {
        this.rich(b.runs, 15, false, '')
      }.width('100%').padding(13).backgroundColor($r('app.color.tint'))
        .borderRadius({ topRight: 12, bottomRight: 12 })
        .borderWidth({ left: 3 }).borderColor($r('app.color.accent'))
    } else if (b.kind === 'item') {
      Row({ space: 9 }) {
        Text(b.label).fontSize(16).fontWeight(FontWeight.Bold).fontColor($r('app.color.accent')).lineHeight(26)
        Column() {
          this.rich(b.runs, 16, false, '')
        }.layoutWeight(1)
      }.alignItems(VerticalAlign.Top).width('100%').padding({ left: 4 + b.level * 7 })
    } else {
      this.rich(b.runs, 16, false, '')
    }
  }

  build() {
    Column({ space: 10 }) {
      ForEach(this.blocks, (b: Block) => {
        this.block(b)
      }, (b: Block) => b.key)
    }.width('100%').alignItems(HorizontalAlign.Start)
  }
}
