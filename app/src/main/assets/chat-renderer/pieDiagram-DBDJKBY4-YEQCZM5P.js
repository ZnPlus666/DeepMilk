import{a as J}from"./chunk-C5GFST2U.js";import{w as V}from"./chunk-GZNHMA23.js";import{a as H}from"./chunk-IXFJR7TE.js";import{a as K}from"./chunk-AU7TRAF5.js";import"./chunk-EI2KSVBN.js";import"./chunk-M73VTG3M.js";import"./chunk-7VGJTVBY.js";import"./chunk-EXIDKRBH.js";import"./chunk-P3DGIUQV.js";import{B as j,C as q}from"./chunk-KAOLJZBZ.js";import"./chunk-D54EBC4I.js";import{a as C,d as Z}from"./chunk-5YB7VN23.js";import{P as W,T as M,U as P,V as R,W as I,X as L,Y as N,Z as B,_ as U,h as l,j as g,v as O}from"./chunk-JWUTCYWV.js";import"./chunk-Q3LNXZBU.js";import"./chunk-G6Q5BFLM.js";import"./chunk-HQT6ZONH.js";import"./chunk-SQRFSQRJ.js";import"./chunk-37XWTDKF.js";import"./chunk-Q7PMYHKA.js";import"./chunk-APEPCRIB.js";var Q=O.pie,D={sections:new Map,showData:!1,config:Q},f=D.sections,y=D.showData,se=structuredClone(Q),ne=l(()=>structuredClone(se),"getConfig"),ce=l(()=>{f=new Map,y=D.showData,M()},"clear"),pe=l(({label:e,value:a})=>{if(a<0)throw new Error(`"${e}" has invalid value: ${a}. Negative values are not allowed in pie charts. All slice values must be >= 0.`);f.has(e)||(f.set(e,a),g.debug(`added new section: ${e}, with value: ${a}`))},"addSection"),de=l(()=>f,"getSections"),ge=l(e=>{y=e},"setShowData"),fe=l(()=>y,"getShowData"),X={getConfig:ne,clear:ce,setDiagramTitle:N,getDiagramTitle:B,setAccTitle:P,getAccTitle:R,setAccDescription:I,getAccDescription:L,addSection:pe,getSections:de,setShowData:ge,getShowData:fe},ue=l((e,a)=>{J(e,a),a.setShowData(e.showData),e.sections.map(a.addSection)},"populateDb"),he={parse:l(async e=>{let a=await K("pie",e);g.debug(a),ue(a,X)},"parse")},me=l(e=>`
  .pieCircle{
    stroke: ${e.pieStrokeColor};
    stroke-width : ${e.pieStrokeWidth};
    opacity : ${e.pieOpacity};
  }
  .pieOuterCircle{
    stroke: ${e.pieOuterStrokeColor};
    stroke-width: ${e.pieOuterStrokeWidth};
    fill: none;
  }
  .pieTitleText {
    text-anchor: middle;
    font-size: ${e.pieTitleTextSize};
    fill: ${e.pieTitleTextColor};
    font-family: ${e.fontFamily};
  }
  .slice {
    font-family: ${e.fontFamily};
    fill: ${e.pieSectionTextColor};
    font-size:${e.pieSectionTextSize};
    // fill: white;
  }
  .legend text {
    fill: ${e.pieLegendTextColor};
    font-family: ${e.fontFamily};
    font-size: ${e.pieLegendTextSize};
  }
`,"getStyles"),ve=me,Se=l(e=>{let a=[...e.values()].reduce((r,o)=>r+o,0),$=[...e.entries()].map(([r,o])=>({label:r,value:o})).filter(r=>r.value/a*100>=1).sort((r,o)=>o.value-r.value);return Z().value(r=>r.value)($)},"createPieArcs"),xe=l((e,a,$,T)=>{g.debug(`rendering pie chart
`+e);let r=T.db,o=U(),A=q(r.getConfig(),o.pie),b=40,s=18,p=4,n=450,u=n,h=H(a),c=h.append("g");c.attr("transform","translate("+u/2+","+n/2+")");let{themeVariables:i}=o,[E]=j(i.pieOuterStrokeWidth);E??=2;let _=A.textPosition,d=Math.min(u,n)/2-b,Y=C().innerRadius(0).outerRadius(d),ee=C().innerRadius(d*_).outerRadius(d*_);c.append("circle").attr("cx",0).attr("cy",0).attr("r",d+E/2).attr("class","pieOuterCircle");let m=r.getSections(),te=Se(m),ae=[i.pie1,i.pie2,i.pie3,i.pie4,i.pie5,i.pie6,i.pie7,i.pie8,i.pie9,i.pie10,i.pie11,i.pie12],v=0;m.forEach(t=>{v+=t});let k=te.filter(t=>(t.data.value/v*100).toFixed(0)!=="0"),S=V(ae);c.selectAll("mySlices").data(k).enter().append("path").attr("d",Y).attr("fill",t=>S(t.data.label)).attr("class","pieCircle"),c.selectAll("mySlices").data(k).enter().append("text").text(t=>(t.data.value/v*100).toFixed(0)+"%").attr("transform",t=>"translate("+ee.centroid(t)+")").style("text-anchor","middle").attr("class","slice"),c.append("text").text(r.getDiagramTitle()).attr("x",0).attr("y",-(n-50)/2).attr("class","pieTitleText");let z=[...m.entries()].map(([t,w])=>({label:t,value:w})),x=c.selectAll(".legend").data(z).enter().append("g").attr("class","legend").attr("transform",(t,w)=>{let G=s+p,ie=G*z.length/2,le=12*s,oe=w*G-ie;return"translate("+le+","+oe+")"});x.append("rect").attr("width",s).attr("height",s).style("fill",t=>S(t.label)).style("stroke",t=>S(t.label)),x.append("text").attr("x",s+p).attr("y",s-p).text(t=>r.getShowData()?`${t.label} [${t.value}]`:t.label);let re=Math.max(...x.selectAll("text").nodes().map(t=>(t==null?void 0:t.getBoundingClientRect().width)??0)),F=u+b+s+p+re;h.attr("viewBox",`0 0 ${F} ${n}`),W(h,n,F,A.useMaxWidth)},"draw"),we={draw:xe},be={parser:he,db:X,renderer:we,styles:ve};export{be as diagram};
