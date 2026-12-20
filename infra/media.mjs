import {execFileSync} from 'node:child_process'
import {writeFileSync} from 'node:fs'
const fixture=(video)=>execFileSync('podman',['exec','twitter-local-app-1','ffmpeg','-loglevel','error','-f','lavfi','-i','color=teal:s=64x64:d=0.5','-threads','1',...video?['-c:v','libx264','-movflags','frag_keyframe+empty_moov','-f','mp4']:['-frames:v','1','-c:v','png','-f','image2pipe'],'pipe:1'])
writeFileSync('target/fixture.png',fixture(false))
writeFileSync('target/fixture.mp4',fixture(true))
console.log('Created local test fixtures without uploading')
